package dev.roxandi.manimals.modules.riding

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalDismountEvent
import dev.roxandi.manimals.api.AnimalInputEvent
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalMountEvent
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.ControllerResolveEvent
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.MovementController
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.RideContext
import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideReasons
import dev.roxandi.manimals.api.RideState
import dev.roxandi.manimals.api.Riding
import dev.roxandi.manimals.api.RidingSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.engine.life.canRide
import dev.roxandi.manimals.modules.riding.domain.GROUND
import dev.roxandi.manimals.modules.riding.domain.GroundController
import dev.roxandi.manimals.modules.riding.domain.HARNESS
import dev.roxandi.manimals.modules.riding.domain.HarnessController
import dev.roxandi.manimals.modules.riding.domain.LEASH
import dev.roxandi.manimals.modules.riding.domain.LeashController
import dev.roxandi.manimals.modules.riding.domain.MountCheck
import dev.roxandi.manimals.modules.riding.domain.Stamina
import dev.roxandi.manimals.modules.riding.domain.WALK
import dev.roxandi.manimals.modules.riding.domain.gaitOf
import dev.roxandi.manimals.modules.riding.domain.heading
import dev.roxandi.manimals.modules.riding.domain.jumpPower
import dev.roxandi.manimals.modules.riding.domain.refusal
import dev.roxandi.manimals.modules.riding.domain.resolve
import dev.roxandi.manimals.modules.riding.domain.saddled
import dev.roxandi.manimals.modules.riding.domain.stepStamina
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.player.PlayerInputEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Vector
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.atan2
import kotlin.math.hypot

// How a mount feels; the numbers are blocks per tick, degrees per tick and points of stamina per tick.
private const val ACCEL = 0.02
private const val BRAKE = 0.04
private const val TURN_RATE = 6.0
private const val DEFAULT_SPEED = 0.2
private const val DEFAULT_STAMINA = 100.0
private const val DRAIN = 1.0
private const val RECOVER = 0.3
private const val REST = 2.0
private const val RESUME = 0.3
private const val RESOLVE_EVERY = 20
private const val LEASH_SLACK = 3.0
private const val CONTROLLER = "controller:"
private const val DEFAULT = "default"

/** Sitting on animals, steering them on the ground and their stamina (R-RIDE-01, R-RIDE-03 … R-RIDE-07). */
@Suppress("TooManyFunctions", "ReturnCount")
public class RidingModule(
    private val services: MAnimals,
    private val plugin: Plugin,
) : AnimalModule,
    Riding,
    Listener {
    override val id: NamespacedId = NamespacedId.of("riding")
    override val requires: Set<NamespacedId> =
        setOf(NamespacedId.of("taming"), NamespacedId.of("ownership"), NamespacedId.of("cosmetics"))

    private class Ride(
        var driver: UUID,
        val seated: MutableList<UUID>,
        var speed: Double,
        var yaw: Double,
        var stamina: Stamina,
        var controller: String = GROUND,
        var age: Int = 0,
    )

    private val rides = ConcurrentHashMap<UUID, Ride>()
    private val inputs = ConcurrentHashMap<UUID, RideInput>()

    // A leashed animal walks after the player who holds the lead; its state is kept like that of a mount.
    private val leashed = ConcurrentHashMap<UUID, RideState>()
    private val loads = ConcurrentHashMap<UUID, Double>()
    private val controllers = ConcurrentHashMap<String, MovementController>()
    private val decorators = CopyOnWriteArrayList<Triple<String, Int, (MovementController) -> MovementController>>()
    private val control get() = services.control()

    init {
        register(GROUND, GroundController)
        register(HARNESS, HarnessController)
        register(LEASH, LeashController)
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onDisable() {
        HandlerList.unregisterAll(this as Listener)
        rides.clear()
        inputs.clear()
        leashed.clear()
        loads.clear()
    }

    override fun onForget(animal: Animal) {
        rides.remove(animal.id)
        leashed.remove(animal.id)
        loads.remove(animal.id)
    }

    override fun driver(animal: Animal): UUID? = rides[animal.id]?.driver

    override fun riders(animal: Animal): List<UUID> = rides[animal.id]?.seated.orEmpty().toList()

    override fun stamina(animal: Animal): Double =
        rides[animal.id]?.let { it.stamina.value / maxStamina(animal) } ?: 1.0

    override fun check(
        animal: Animal,
        player: Player,
    ): String? {
        val species = services.species().get(animal.species)
        val spec = species?.riding
        val stage = species?.stages?.firstOrNull { it.name == animal.stage }
        val trust = services.taming()?.trust(animal) ?: 0.0
        return refusal(
            MountCheck(
                rideable = spec != null,
                grownUp = species?.stages.isNullOrEmpty() || canRide(animal.stage ?: "adult", stage?.rideable),
                mayRide = services.ownership()?.can(animal, player.uniqueId, AccessRights.RIDE) != false,
                regionOpen = open(animal, player),
                trust = trust,
                minTrust = spec?.minTrust ?: 0.0,
                saddled = saddled(spec?.requires.orEmpty(), worn(animal)),
                seatFree = rides[animal.id]?.seated.orEmpty().size < seats(animal),
            ),
        )
    }

    override fun mount(
        animal: Animal,
        player: Player,
    ): String? {
        check(animal, player)?.let { return it }
        val body = control.body(animal) ?: return RideReasons.NOT_RIDEABLE
        if (!AnimalMountEvent(animal, player).callEvent() || !body.addPassenger(player)) return RideReasons.CANCELLED
        val ride =
            rides.getOrPut(animal.id) {
                Ride(player.uniqueId, mutableListOf(), 0.0, body.location.yaw.toDouble(), full(animal))
            }
        ride.seated += player.uniqueId
        if (ride.seated.size == 1) control.emit(animal, "mount")
        return null
    }

    override fun dismount(animal: Animal) {
        val ride = rides[animal.id] ?: return
        control.body(animal)?.eject()
        ride.seated.toList().forEach { uuid -> plugin.server.getPlayer(uuid)?.let { left(animal, it) } }
    }

    override fun onInteract(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): Boolean {
        if (!item.type.isAir || player.isSneaking ||
            services.species().get(animal.species)?.riding == null
        ) {
            return false
        }
        val reason = mount(animal, player) ?: return true
        player.sendMessage(MiniMessage.miniMessage().deserialize(services.texts().line("riding.$reason", player)))
        return true
    }

    @EventHandler
    public fun dismounted(event: EntityDismountEvent) {
        val player = event.entity as? Player ?: return
        val animal = services.animals().get(event.dismounted) ?: return
        left(animal, player)
    }

    @EventHandler
    public fun input(event: PlayerInputEvent) {
        val key = event.input
        val input =
            RideInput(
                forward = (if (key.isForward) 1.0 else 0.0) - (if (key.isBackward) 1.0 else 0.0),
                strafe = (if (key.isLeft) 1.0 else 0.0) - (if (key.isRight) 1.0 else 0.0),
                jump = key.isJump,
                sprint = key.isSprint,
            )
        steer(event.player, input)
    }

    /** What [player] asks for now; the animal they steer follows it on its next turn. */
    internal fun steer(
        player: Player,
        input: RideInput,
    ) {
        inputs[player.uniqueId] = input
        val body = player.vehicle ?: return
        val animal = services.animals().get(body) ?: return
        if (rides[animal.id]?.driver == player.uniqueId) AnimalInputEvent(animal, player, input).callEvent()
    }

    override fun register(
        id: String,
        controller: MovementController,
    ) {
        controllers[id] = controller
    }

    override fun decorate(
        id: String,
        priority: Int,
        decorator: (MovementController) -> MovementController,
    ) {
        decorators += Triple(id, priority, decorator)
    }

    override fun setLoad(
        animal: Animal,
        load: Double,
    ) {
        loads[animal.id] = load
    }

    override fun controllerOf(animal: Animal): String? =
        rides[animal.id]?.controller ?: if (leashed.containsKey(animal.id)) LEASH else null

    override fun onSimulate(turn: SimulationTurn) {
        val animal = turn.animal
        val body = control.body(animal) ?: return
        val ride = rides[animal.id]
        if (ride == null) {
            leashTurn(animal, body)
        } else {
            // R-RIDE-10: a region that no longer allows riding throws the riders off.
            if (ride.age % RESOLVE_EVERY == 0 && !open(animal, plugin.server.getPlayer(ride.driver))) {
                dismount(animal)
            } else {
                rideTurn(animal, body, ride)
            }
        }
    }

    private fun rideTurn(
        animal: Animal,
        body: Mob,
        ride: Ride,
    ) {
        val input = inputs[ride.driver] ?: RideInput.NONE
        val spec = services.species().get(animal.species)?.riding ?: RidingSpec()
        val gait = gaitOf(input, ride.stamina.exhausted)
        ride.stamina = stepStamina(ride.stamina, maxStamina(animal), gait, DRAIN, RECOVER, REST, RESUME)
        if (ride.age++ % RESOLVE_EVERY == 0) {
            ride.controller = chosen(animal, plugin.server.getPlayer(ride.driver), situationOf(animal, body), spec)
        }
        val context = context(animal, spec, gait, input.forward < 0.0, null)
        val next = controller(ride.controller).step(RideState(ride.speed, ride.yaw), input, context)
        ride.speed = next.speed
        ride.yaw = next.yaw
        move(animal, body, next, input.jump)
    }

    // R-RIDE-02: a leashed animal that could be ridden goes after the holder, at a walk, until it is close.
    private fun leashTurn(
        animal: Animal,
        body: Mob,
    ) {
        val holder = (if (body.isLeashed) body.leashHolder else null) as? Player
        val spec = services.species().get(animal.species)?.riding
        if (holder == null || spec == null) {
            leashed.remove(animal.id)
            return
        }
        val dx = holder.location.x - body.location.x
        val dz = holder.location.z - body.location.z
        val aim = Math.toDegrees(-atan2(dx, dz))
        val gait = if (hypot(dx, dz) > LEASH_SLACK) WALK else null
        val state = leashed[animal.id] ?: RideState(0.0, body.location.yaw.toDouble())
        val next = controller(LEASH).step(state, RideInput.NONE, context(animal, spec, gait, false, aim))
        leashed[animal.id] = next
        move(animal, body, next, false)
    }

    private fun context(
        animal: Animal,
        spec: RidingSpec,
        gait: String?,
        backwards: Boolean,
        aim: Double?,
    ) = RideContext(
        top = animal.geneNumbers["speed"] ?: DEFAULT_SPEED,
        gaits = spec.gaits,
        gait = gait,
        backwards = backwards,
        accel = ACCEL,
        brake = BRAKE,
        turnRate = TURN_RATE,
        load = loads[animal.id] ?: 0.0,
        draft = animal.geneNumbers["draft"] ?: 1.0,
        aim = aim,
    )

    private fun move(
        animal: Animal,
        body: Mob,
        state: RideState,
        jump: Boolean,
    ) {
        val (x, z) = heading(state.yaw, state.speed)
        val up = if (jump && body.isOnGround) jumpPower(animal.geneNumbers["jump"] ?: 0.0) else body.velocity.y
        body.setRotation(state.yaw.toFloat(), 0f)
        body.velocity = Vector(x, up, z)
    }

    // R-RIDE-02: the first step that names a controller wins.
    private fun chosen(
        animal: Animal,
        rider: Player?,
        situation: String,
        spec: RidingSpec,
    ): String {
        val event = ControllerResolveEvent(animal, rider, situation).also { it.callEvent() }.controller
        val own =
            services
                .cosmetics()
                ?.enabled(animal)
                .orEmpty()
                .firstOrNull { it.startsWith(CONTROLLER) }
        return resolve(
            event = event,
            individual = own?.removePrefix(CONTROLLER),
            situation = spec.controllers[situation],
            breed = null,
            species = spec.controllers[DEFAULT],
            // Nothing names one: the situation uses the controller of its own name, when there is one.
            global = situation.takeIf(controllers::containsKey) ?: GROUND,
        )
    }

    private fun situationOf(
        animal: Animal,
        body: Mob,
    ): String =
        when {
            HARNESS in services.cosmetics()?.enabled(animal).orEmpty() -> HARNESS
            body.isInWater -> "water"
            else -> GROUND
        }

    // An id nobody registered, or one a decorator wraps, still gives a controller: the ground one is the way out.
    private fun controller(id: String): MovementController =
        decorators
            .filter { it.first == id }
            .sortedBy { it.second }
            .fold(controllers[id] ?: GroundController) { current, wrap -> wrap.third(current) }

    private fun left(
        animal: Animal,
        player: Player,
    ) {
        val ride = rides[animal.id] ?: return
        if (!ride.seated.remove(player.uniqueId)) return
        inputs.remove(player.uniqueId)
        AnimalDismountEvent(animal, player).callEvent()
        if (ride.seated.isEmpty()) {
            rides.remove(animal.id)
            control.emit(animal, "dismount")
        } else if (ride.driver == player.uniqueId) {
            ride.driver = ride.seated.first()
        }
    }

    // R-BRG-04: without a protection bridge every place is open.
    private fun open(
        animal: Animal,
        player: Player?,
    ): Boolean {
        val at = control.body(animal)?.location ?: return true
        val guard = services.protection() ?: return true
        val extra =
            services
                .species()
                .get(animal.species)
                ?.riding
                ?.requireFlag
        return guard.allowed(ProtectionFlags.RIDE, at, player) && (extra == null || guard.allowed(extra, at, player))
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun hurt(event: EntityDamageEvent) {
        val animal = services.animals().get(event.entity) ?: return
        if (!rides.containsKey(animal.id)) return
        if (services
                .species()
                .get(animal.species)
                ?.riding
                ?.dismountOnDamage == true
        ) {
            dismount(animal)
        }
    }

    private fun worn(animal: Animal): List<String> =
        services
            .cosmetics()
            ?.worn(animal)
            ?.values
            ?.flatten()
            .orEmpty()

    private fun seats(animal: Animal): Int =
        control
            .modelOf(animal)
            ?.let { services.models()?.listBones(it) }
            .orEmpty()
            .count { it.startsWith("seat#") }
            .coerceAtLeast(1)

    private fun maxStamina(animal: Animal): Double = animal.geneNumbers["stamina"] ?: DEFAULT_STAMINA

    private fun full(animal: Animal) = Stamina(maxStamina(animal))
}
