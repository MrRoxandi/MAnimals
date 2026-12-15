package dev.roxandi.manimals.modules.riding

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalDismountEvent
import dev.roxandi.manimals.api.AnimalInputEvent
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalMountEvent
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideReasons
import dev.roxandi.manimals.api.Riding
import dev.roxandi.manimals.api.RidingSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.engine.life.canRide
import dev.roxandi.manimals.modules.riding.domain.MountCheck
import dev.roxandi.manimals.modules.riding.domain.Stamina
import dev.roxandi.manimals.modules.riding.domain.gaitOf
import dev.roxandi.manimals.modules.riding.domain.heading
import dev.roxandi.manimals.modules.riding.domain.jumpPower
import dev.roxandi.manimals.modules.riding.domain.refusal
import dev.roxandi.manimals.modules.riding.domain.saddled
import dev.roxandi.manimals.modules.riding.domain.stepSpeed
import dev.roxandi.manimals.modules.riding.domain.stepStamina
import dev.roxandi.manimals.modules.riding.domain.stepYaw
import dev.roxandi.manimals.modules.riding.domain.targetSpeed
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.player.PlayerInputEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Vector
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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
    )

    private val rides = ConcurrentHashMap<UUID, Ride>()
    private val inputs = ConcurrentHashMap<UUID, RideInput>()
    private val control get() = services.control()

    override fun onEnable(snapshot: ContentSnapshot) {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onDisable() {
        HandlerList.unregisterAll(this as Listener)
        rides.clear()
        inputs.clear()
    }

    override fun onForget(animal: Animal) {
        rides.remove(animal.id)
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

    override fun onSimulate(turn: SimulationTurn) {
        val animal = turn.animal
        val ride = rides[animal.id] ?: return
        val body = control.body(animal) ?: return
        val input = inputs[ride.driver] ?: RideInput.NONE
        val spec = services.species().get(animal.species)?.riding ?: RidingSpec()
        val gait = gaitOf(input, ride.stamina.exhausted)
        ride.stamina = stepStamina(ride.stamina, maxStamina(animal), gait, DRAIN, RECOVER, REST, RESUME)
        val top = animal.geneNumbers["speed"] ?: DEFAULT_SPEED
        ride.speed = stepSpeed(ride.speed, targetSpeed(top, spec.gaits, gait, input.forward < 0.0), ACCEL, BRAKE)
        ride.yaw = stepYaw(ride.yaw, input.strafe, TURN_RATE)
        val (x, z) = heading(ride.yaw, ride.speed)
        val jumps = input.jump && body.isOnGround
        val up = if (jumps) jumpPower(animal.geneNumbers["jump"] ?: 0.0) else body.velocity.y
        body.setRotation(ride.yaw.toFloat(), 0f)
        body.velocity = Vector(x, up, z)
    }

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
