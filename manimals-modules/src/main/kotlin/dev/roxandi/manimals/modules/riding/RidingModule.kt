package dev.roxandi.manimals.modules.riding

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent
import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalDismountEvent
import dev.roxandi.manimals.api.AnimalInputEvent
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalMountEvent
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.ControllerResolveEvent
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.MovementController
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RideContext
import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideReasons
import dev.roxandi.manimals.api.RideState
import dev.roxandi.manimals.api.Riding
import dev.roxandi.manimals.api.RidingSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.engine.life.canRide
import dev.roxandi.manimals.modules.riding.domain.GALLOP
import dev.roxandi.manimals.modules.riding.domain.GROUND
import dev.roxandi.manimals.modules.riding.domain.GroundController
import dev.roxandi.manimals.modules.riding.domain.HARNESS
import dev.roxandi.manimals.modules.riding.domain.HarnessController
import dev.roxandi.manimals.modules.riding.domain.LEASH
import dev.roxandi.manimals.modules.riding.domain.LeashController
import dev.roxandi.manimals.modules.riding.domain.MountCheck
import dev.roxandi.manimals.modules.riding.domain.SpatialController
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
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeModifier
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.entity.minecart.StorageMinecart
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.player.PlayerInputEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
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
private const val DRIFT_SHARE = 0.2
private const val MAX_PITCH = 30.0
private const val FULL_TURN = 360.0
private const val FEED_REST_TICKS = 20L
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
private val STEP = NamespacedKey("manimals", "ride_step")
private val ENERGY = NamespacedId.of("energy")

private class Ride(
    var driver: UUID,
    var speed: Double,
    var yaw: Double,
    val energy: Energy,
    var controller: String = GROUND,
    var situation: String? = null,
    var age: Int = 0,
) {
    val seated = linkedMapOf<UUID, Seat>()
    val riders get() = seated.keys.toList()
    val hasRiders get() = seated.values.any { it.admitted }
    val flying get() = controller == "flying" || controller == "hover"

    fun leave(player: UUID): Seat? {
        val seat = seated.remove(player) ?: return null
        if (driver == player && seated.isNotEmpty()) {
            val next = seated.entries.firstOrNull { it.value.admitted }
            driver = next?.key ?: seated.keys.first()
        }
        return seat
    }

    fun animation(
        gait: String?,
        next: RideState,
    ): String =
        when {
            controller == "swimming" -> "swim"
            !flying -> "ride_${gait ?: "idle"}"
            (next.vertical ?: 0.0) < 0 -> "glide"
            controller == "hover" && gait == null -> "fly_idle"
            else -> "fly"
        }
}

private class Energy(
    var stamina: Stamina,
    var cooldown: Long = 0,
)

private class Seat(
    val body: UUID,
    val actor: ActorSession?,
    val admitted: Boolean,
) {
    var revoked = !admitted
    var input = RideInput.NONE
}

private fun Mob.removeRider(player: Player): Boolean {
    removePassenger(player)
    // A dismount callback can leave the passenger seated even if removal was requested successfully.
    return player !in passengers
}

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

    private val reserves = ConcurrentHashMap<UUID, Energy>()
    private val mounts = ConcurrentHashMap<UUID, Seat>()
    private val rides = ConcurrentHashMap<UUID, Ride>()

    // A leashed animal walks after the player who holds the lead; its state is kept like that of a mount.
    private class Lead(
        var state: RideState,
        var controller: String = LEASH,
        var age: Int = 0,
    )

    private val leashed = ConcurrentHashMap<UUID, Lead>()
    private val trailers = Trailers(plugin.server)
    private val loads = ConcurrentHashMap<UUID, Double>()
    private val controllers = ConcurrentHashMap<String, MovementController>()
    private val decorators = CopyOnWriteArrayList<Triple<String, Int, (MovementController) -> MovementController>>()
    private val control get() = services.control()

    init {
        register(GROUND, GroundController)
        register(HARNESS, HarnessController)
        register(LEASH, LeashController)
        SpatialController.entries.forEach { register(it.name.lowercase(), it) }
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onDisable() {
        HandlerList.unregisterAll(this as Listener)
        mounts.clear()
        reserves.clear()
        rides.clear()
        leashed.clear()
        trailers.clear()
        loads.clear()
    }

    override fun onForget(animal: Animal) = onDematerialize(animal)

    override fun onDematerialize(animal: Animal) {
        rides.remove(animal.id)?.let { ride ->
            ride.seated.forEach { (id, seat) -> mounts.remove(id, seat) }
            reset(animal)
        }
        reserves.remove(animal.id)
        leashed.remove(animal.id)
        trailers.detach(animal.id)
        loads.remove(animal.id)
    }

    override fun driver(animal: Animal): UUID? = rides[animal.id]?.driver?.takeIf { mounts[it]?.revoked == false }

    override fun riders(animal: Animal): List<UUID> = rides[animal.id]?.riders.orEmpty()

    override fun stamina(animal: Animal): Double =
        reserves[animal.id]?.let { it.stamina.value / maxStamina(animal) } ?: 1.0

    override fun fed(animal: Animal) {
        if (!control.allows(animal, "riding")) return
        reserves[animal.id]?.let { rest(animal, it, FEED_REST_TICKS) }
    }

    override fun layout(
        player: Player,
        gallop: String?,
        jump: String?,
    ) = InputMapper.layout(player, gallop, jump)

    override fun check(
        animal: Animal,
        player: Player,
    ): String? {
        if (!control.allows(animal, "riding")) return RideReasons.NOT_RIDEABLE
        val species = services.species().get(animal.species)
        val spec = species?.riding
        val stage = species?.stages?.firstOrNull { it.name == animal.stage }
        val trust = services.taming()?.trust(animal) ?: 0.0
        return refusal(
            MountCheck(
                rideable = spec != null,
                grownUp = species?.stages.isNullOrEmpty() || canRide(animal.stage ?: "adult", stage?.rideable),
                mayRide = mayRide(animal, player.uniqueId),
                regionOpen = open(animal, player),
                trust = trust,
                minTrust = spec?.minTrust ?: 0.0,
                saddled = saddled(spec?.requires.orEmpty(), worn(animal)),
                seatFree = rides[animal.id]?.seated.orEmpty().size < seats(animal),
            ),
        )
    }

    private fun mayRide(
        animal: Animal,
        player: UUID,
        actor: ActorSession? = null,
    ): Boolean = services.ownership()?.can(animal, player, AccessRights.RIDE) != false && actor?.current() != false

    override fun mount(
        animal: Animal,
        player: Player,
    ): String? {
        if (mounts[player.uniqueId]?.revoked == true) return RideReasons.CANCELLED
        val actor = services.identities()?.session(player.uniqueId)
        check(animal, player)?.let { return it }
        val body = control.body(animal) ?: return RideReasons.NOT_RIDEABLE
        if (!AnimalMountEvent(animal, player).callEvent() || !control.allows(animal, "riding") ||
            !mayRide(animal, player.uniqueId, actor)
        ) {
            return RideReasons.CANCELLED
        }
        if (!body.addPassenger(player)) return RideReasons.CANCELLED
        val admitted = mayRide(animal, player.uniqueId, actor)
        if (!admitted && body.removeRider(player)) return RideReasons.CANCELLED
        val seat = Seat(body.uniqueId, actor, admitted)
        track(animal, player, body, seat)
        return if (admitted) null else RideReasons.CANCELLED
    }

    private fun track(
        animal: Animal,
        player: Player,
        body: Mob,
        seat: Seat,
    ) {
        val ride =
            rides.getOrPut(animal.id) {
                val energy = reserves.getOrPut(animal.id) { Energy(full(animal)) }
                val step = body.getAttribute(Attribute.STEP_HEIGHT)
                if (step != null && step.value < 1.0) {
                    step.addTransientModifier(
                        AttributeModifier(STEP, 1.0 - step.value, AttributeModifier.Operation.ADD_NUMBER),
                    )
                }
                Ride(player.uniqueId, 0.0, body.location.yaw.toDouble(), energy)
            }
        val first = seat.admitted && !ride.hasRiders
        if (first) ride.driver = player.uniqueId
        ride.seated[player.uniqueId] = seat
        leashed.remove(animal.id)
        mounts[player.uniqueId] = seat
        if (first) control.emit(animal, "mount")
    }

    override fun dismount(animal: Animal) {
        val ride = rides[animal.id] ?: return
        val body = control.body(animal) ?: return
        val seated = ride.seated.toMap()
        seated.values.forEach { it.revoked = true }
        body.eject()
        seated.forEach { (id, seat) ->
            val player = localPlayer(id) ?: return@forEach
            if (mounts[id] === seat && player !in body.passengers) left(animal, player)
        }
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

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun dismounted(event: EntityDismountEvent) {
        val player = event.entity as? Player ?: return
        val animal = services.animals().get(event.dismounted) ?: return
        left(animal, player)
    }

    @EventHandler
    public fun input(event: PlayerInputEvent) {
        val animal = mounted(event.player) ?: return
        val layout =
            services
                .species()
                .get(animal.species)
                ?.riding
                ?.input
                .orEmpty()
        steer(event.player, InputMapper.map(event.player, event.input, layout), animal)
    }

    @EventHandler(ignoreCancelled = true)
    public fun swap(event: PlayerSwapHandItemsEvent) {
        val animal = mounted(event.player) ?: return
        if (activate(animal, event.player)) event.isCancelled = true
    }

    internal fun activate(
        animal: Animal,
        player: Player,
    ): Boolean {
        val ride = rides[animal.id]?.takeIf { control.allows(animal, "riding") } ?: return false
        if (ride.driver != player.uniqueId || !authorized(animal, player.uniqueId)) return false
        val species = services.species().get(animal.species) ?: return false
        val key = species.riding?.input?.get("ability_1") ?: "SWAP_HANDS"
        if (key != "SWAP_HANDS") return false
        val trait = species.traits.values.firstOrNull { it.active && it.id in animal.traits } ?: return false
        val energy = ride.energy
        val left = energy.stamina.value - trait.cost
        if (energy.cooldown <= 0 && !energy.stamina.exhausted && left >= 0) {
            energy.stamina = Stamina(left, left == 0.0)
            energy.cooldown = trait.cooldown
            control.emit(animal, "ability", mapOf("trait" to trait.id))
        }
        return true
    }

    private fun localPlayer(id: UUID): Player? =
        plugin.server.getPlayer(id)?.takeIf { plugin.server.isOwnedByCurrentRegion(it) }

    private fun mounted(player: Player): Animal? {
        val id = mounts[player.uniqueId]?.body ?: return null
        val body = plugin.server.getEntity(id) ?: return null
        return services.animals().get(body)?.takeIf { it.profile.allows("riding") }
    }

    /** What [player] asks for now; the animal they steer follows it on its next turn. */
    internal fun steer(
        player: Player,
        input: RideInput,
        animal: Animal? = mounted(player),
    ) {
        if (animal == null || !control.allows(animal, "riding") || !authorized(animal, player.uniqueId)) return
        mounts[player.uniqueId]?.input = input
        if (rides[animal.id]?.driver == player.uniqueId) AnimalInputEvent(animal, player, input).callEvent()
    }

    private fun authorized(
        animal: Animal,
        rider: UUID,
    ): Boolean {
        val seat = mounts[rider] ?: return false
        val body = control.body(animal) ?: return false
        if (body.uniqueId != seat.body) return false
        val allowed = !seat.revoked && mayRide(animal, rider, seat.actor)
        if (mounts[rider] !== seat) return false
        if (allowed && !seat.revoked) return true
        seat.revoked = true
        val player = localPlayer(rider) ?: return false
        if (body.removeRider(player) && mounts[rider] === seat) left(animal, player)
        return false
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
        require(load.isFinite() && load >= 0)
        if (!control.allows(animal, "riding")) return
        loads[animal.id] = load
    }

    override fun hitch(
        animal: Animal,
        cart: StorageMinecart?,
        stackWeight: Double,
    ): Boolean {
        if (cart == null) {
            trailers.detach(animal.id)
            return true
        }
        require(stackWeight.isFinite() && stackWeight >= 0)
        if (!control.allows(animal, "riding")) return false
        val body = control.body(animal) ?: return false
        return harnessed(animal) && trailers.attach(animal.id, body, cart, stackWeight)
    }

    override fun controllerOf(animal: Animal): String? = rides[animal.id]?.controller ?: leashed[animal.id]?.controller

    @EventHandler
    public fun removed(event: EntityRemoveFromWorldEvent) {
        if (event.entity is Mob) trailers.unload(event.entity.uniqueId)
    }

    override fun onSimulate(turn: SimulationTurn) {
        val animal = turn.animal
        val body = control.body(animal) ?: return
        val ride = rides[animal.id]
        reserves[animal.id]?.let { energy ->
            energy.cooldown = (energy.cooldown - turn.elapsed).coerceAtLeast(0)
            if (ride == null) rest(animal, energy, turn.elapsed)
        }
        if (ride == null) {
            leashTurn(animal, body)
        } else {
            // R-RIDE-10: a region that no longer allows riding throws the riders off.
            if (ride.age % RESOLVE_EVERY == 0 && !open(animal, localPlayer(ride.driver))) {
                dismount(animal)
            } else {
                rideTurn(animal, body, ride)
            }
        }
    }

    private fun checkPassengers(
        animal: Animal,
        ride: Ride,
    ) {
        if (ride.seated.size > 1) {
            ride.riders.forEach { if (it != ride.driver) authorized(animal, it) }
        }
    }

    private fun rideTurn(
        animal: Animal,
        body: Mob,
        ride: Ride,
    ) {
        val driver = ride.driver
        val seat = mounts[driver] ?: return

        fun current() = rides[animal.id] === ride && ride.driver == driver && mounts[driver] === seat

        checkPassengers(animal, ride)
        if (!current() || !authorized(animal, driver)) return
        val input = seat.input
        val spec = services.species().get(animal.species)?.riding ?: return dismount(animal)
        val energy = ride.energy
        val gait = gaitOf(input, energy.stamina.exhausted)
        val cargo = trailers.pull(animal.id, body, harnessed(animal), kotlin.math.abs(ride.speed))
        val base = context(animal, spec, gait, input.forward < 0.0, null, cargo)
        val context = steering(animal, ride, input, body, spec, base)
        val flying = ride.flying
        val result = controller(ride.controller).step(RideState(ride.speed, ride.yaw), input, context)
        val next = if (flying) permitted(body, ride, result) else result
        val turn = Math.IEEEremainder(next.yaw - ride.yaw, FULL_TURN).coerceIn(-TURN_RATE, TURN_RATE)
        val drift = if (!flying && gait == GALLOP) turn * DRIFT_SHARE else 0.0
        val moved = move(animal, body, next, input.jump, next.yaw - drift) { current() && authorized(animal, driver) }
        if (!moved || !current()) return
        spend(animal, energy, context, flying, next)
        ride.speed = next.speed
        ride.yaw = next.yaw
        val pitch = Math.toDegrees(-atan2(body.velocity.y, context.top)).coerceIn(-MAX_PITCH, MAX_PITCH)
        control.ridingPose(animal, ride.animation(gait, next), pitch, -turn)
    }

    private fun spend(
        animal: Animal,
        energy: Energy,
        context: RideContext,
        flying: Boolean,
        next: RideState,
    ) {
        if (flying && context.landing && !context.grounded) return
        val powered = flying && (!context.grounded || (next.vertical ?: 0.0) > 0)
        energy.stamina =
            stepStamina(
                energy.stamina,
                maxStamina(animal),
                if (powered) GALLOP else context.gait,
                if (powered) context.flight.staminaDrain else DRAIN,
                recovery(animal),
                REST,
                RESUME,
            )
    }

    private fun permitted(
        body: Mob,
        ride: Ride,
        next: RideState,
    ): RideState {
        body.fallDistance = 0f
        val guard = services.protection() ?: return next
        val (x, z) = heading(next.yaw, next.speed)
        val at = body.location.add(x, next.vertical ?: 0.0, z)
        return if (guard.allowed(ProtectionFlags.FLY, at, localPlayer(ride.driver))) {
            next
        } else {
            next.copy(speed = 0.0, vertical = -BRAKE)
        }
    }

    private fun steering(
        animal: Animal,
        ride: Ride,
        input: RideInput,
        body: Mob,
        spec: RidingSpec,
        base: RideContext,
    ): RideContext {
        val rider = localPlayer(ride.driver)
        val current = situationOf(animal, body)
        val takeoff = input.jump || (input.sprint && ride.speed >= base.top)
        val situation = if (current == GROUND && takeoff && "air" in spec.controllers) "air" else current
        if (ride.age++ % RESOLVE_EVERY == 0 || situation != ride.situation) {
            ride.situation = situation
            ride.controller = chosen(animal, rider, situation, spec)
        }
        val blocked = ride.flying && services.protection()?.allowed(ProtectionFlags.FLY, body.location, rider) == false
        return base.copy(
            pitch = rider?.location?.pitch?.toDouble() ?: 0.0,
            grounded = body.isOnGround,
            flight = spec.flight,
            clearance = spec.flight.maxHeight - body.location.y,
            landing = blocked || ride.energy.stamina.exhausted || control.needs(animal)[ENERGY] == 0.0,
        )
    }

    // R-RIDE-02: a leashed animal that could be ridden goes after the holder, at a walk, until it is close.
    private fun leashTurn(
        animal: Animal,
        body: Mob,
    ) {
        val holder = (if (body.isLeashed) body.leashHolder else null) as? Player
        val spec = services.species().get(animal.species)?.riding
        if (holder == null || spec == null || !plugin.server.isOwnedByCurrentRegion(holder)) {
            leashed.remove(animal.id)
            return
        }
        val dx = holder.location.x - body.location.x
        val dz = holder.location.z - body.location.z
        val aim = Math.toDegrees(-atan2(dx, dz))
        val gait = if (hypot(dx, dz) > LEASH_SLACK) WALK else null
        val lead = leashed.getOrPut(animal.id) { Lead(RideState(0.0, body.location.yaw.toDouble())) }
        if (lead.age++ % RESOLVE_EVERY == 0) lead.controller = chosen(animal, null, LEASH, spec)
        val next = controller(lead.controller).step(lead.state, RideInput.NONE, context(animal, spec, gait, false, aim))
        lead.state = next
        move(animal, body, next, false)
    }

    private fun context(
        animal: Animal,
        spec: RidingSpec,
        gait: String?,
        backwards: Boolean,
        aim: Double?,
        cargo: Double = 0.0,
    ) = RideContext(
        top = animal.geneNumbers["speed"] ?: DEFAULT_SPEED,
        gaits = spec.gaits,
        gait = gait,
        backwards = backwards,
        accel = ACCEL,
        brake = BRAKE,
        turnRate = TURN_RATE,
        load = (loads[animal.id] ?: 0.0) + cargo,
        draft = animal.geneNumbers["draft"] ?: 1.0,
        aim = aim,
    )

    private inline fun move(
        animal: Animal,
        body: Mob,
        state: RideState,
        jump: Boolean,
        headingYaw: Double = state.yaw,
        current: () -> Boolean = { true },
    ): Boolean {
        val (x, z) = heading(headingYaw, state.speed)
        val up = if (jump && body.isOnGround) jumpPower(animal.geneNumbers["jump"] ?: 0.0) else body.velocity.y
        val at = body.location.add(x, state.vertical ?: up, z)
        val policies = services.profiles()
        val blocked =
            policies?.permits(animal.profile, ProfileAction.ENTER, at) == false ||
                (state.vertical != null && policies?.permits(animal.profile, ProfileAction.FLIGHT, at) == false)
        if (!current()) return false
        if (blocked) {
            body.velocity = Vector(0.0, minOf(body.velocity.y, 0.0), 0.0)
        } else {
            body.setRotation(state.yaw.toFloat(), 0f)
            body.velocity = Vector(x, state.vertical ?: up, z)
        }
        return true
    }

    // R-RIDE-02: the first step that names a controller wins.
    private fun chosen(
        animal: Animal,
        rider: Player?,
        situation: String,
        spec: RidingSpec,
    ): String {
        val event = ControllerResolveEvent(animal, rider, situation).also { it.callEvent() }.controller
        val species = services.species().get(animal.species)
        val trait =
            species?.traits?.values?.firstNotNullOfOrNull {
                if (it.id in
                    animal.traits
                ) {
                    it.controller
                } else {
                    null
                }
            }
        val own =
            services
                .cosmetics()
                ?.enabled(animal)
                .orEmpty()
                .firstOrNull { it.startsWith(CONTROLLER) }
        return resolve(
            event = event,
            individual = own?.removePrefix(CONTROLLER) ?: trait,
            situation = spec.controllers[situation],
            breed = animal.breed?.let { species?.breeds?.get(it)?.controller },
            species = spec.controllers[DEFAULT],
            global = fallback(situation, species?.movement),
        )
    }

    private fun fallback(
        situation: String,
        movement: MovementClass?,
    ): String {
        val id =
            when {
                situation == LEASH || situation == HARNESS -> situation
                movement == MovementClass.WATER -> "swimming"
                movement == MovementClass.AMPHIBIOUS -> if (situation == "water") "swimming" else GROUND
                else -> movement?.name?.lowercase()
            }
        return id?.takeIf(controllers::containsKey) ?: GROUND
    }

    private fun harnessed(animal: Animal) = HARNESS in services.cosmetics()?.enabled(animal).orEmpty()

    private fun situationOf(
        animal: Animal,
        body: Mob,
    ): String =
        when {
            harnessed(animal) -> HARNESS
            body.isInWater -> "water"
            !body.isOnGround -> "air"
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
        val seat = ride.leave(player.uniqueId) ?: return
        mounts.remove(player.uniqueId, seat)
        if (ride.seated.isEmpty()) {
            rides.remove(animal.id)
            reset(animal)
        }
        if (seat.admitted) {
            if (!ride.hasRiders) control.emit(animal, "dismount")
            AnimalDismountEvent(animal, player).callEvent()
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
        if (!animal.profile.allows("riding") || !rides.containsKey(animal.id)) return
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

    private fun reset(animal: Animal) {
        control.ridingPose(animal, null, 0.0, 0.0)
        val step = control.body(animal)?.getAttribute(Attribute.STEP_HEIGHT) ?: return
        step.modifiers.filter { it.key == STEP }.forEach(step::removeModifier)
    }

    private fun recovery(animal: Animal) = (animal.geneNumbers["recovery"] ?: RECOVER).coerceAtLeast(0.0)

    private fun rest(
        animal: Animal,
        energy: Energy,
        ticks: Long,
    ) {
        val max = maxStamina(animal)
        energy.stamina = stepStamina(energy.stamina, max, null, DRAIN, recovery(animal) * ticks, REST, RESUME)
        if (energy.cooldown == 0L && energy.stamina.value == max && !rides.containsKey(animal.id)) {
            reserves.remove(animal.id)
        }
    }

    private fun maxStamina(animal: Animal): Double = animal.geneNumbers["stamina"]?.takeIf { it > 0 } ?: DEFAULT_STAMINA

    private fun full(animal: Animal) = Stamina(maxStamina(animal))
}
