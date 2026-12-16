package dev.roxandi.manimals.api

import org.bukkit.entity.Player
import org.bukkit.entity.minecart.StorageMinecart
import org.bukkit.event.HandlerList
import java.util.UUID

/** A block occupied by the feet of a carrier. */
public data class Cell(
    public val x: Int,
    public val y: Int,
    public val z: Int,
)

/** Select a neighbouring cell on the entity thread, or null to stop. */
public fun interface Navigator {
    public fun next(
        start: Cell,
        goal: Cell,
        passable: (Cell) -> Boolean,
    ): Cell?
}

/** Absolute flight ceiling and stamina points spent per tick. */
public data class FlightSpec(
    public val maxHeight: Int = 220,
    public val staminaDrain: Double = 0.1,
    public val glide: Boolean = true,
    public val dive: Boolean = true,
)

/** Why a player may not sit on an animal; the key of the message `riding.<reason>`. */
public object RideReasons {
    public const val NOT_RIDEABLE: String = "not_rideable"
    public const val TOO_YOUNG: String = "too_young"
    public const val NOT_ALLOWED: String = "not_allowed"
    public const val NO_TRUST: String = "no_trust"
    public const val NO_SADDLE: String = "no_saddle"
    public const val FULL: String = "full"
    public const val REGION: String = "region"
    public const val CANCELLED: String = "cancelled"
}

/** What a rider asks for in one tick, from -1 to 1 on each axis (R-RIDE-01). */
public data class RideInput(
    /** Forward is positive. */
    public val forward: Double = 0.0,
    /** Left is positive. */
    public val strafe: Double = 0.0,
    public val jump: Boolean = false,
    public val sprint: Boolean = false,
) {
    public companion object {
        public val NONE: RideInput = RideInput()
    }
}

/** How a mount moves: its speed in blocks per tick (negative backwards) and the heading in degrees. */
public data class RideState(
    public val speed: Double = 0.0,
    public val yaw: Double = 0.0,
    /** Null leaves vertical motion to vanilla gravity and jumping. */
    public val vertical: Double? = null,
)

/** What a controller knows in one tick (R-RIDE-01, R-RIDE-11). */
public data class RideContext(
    /** The top speed, the gene `speed`, in blocks per tick. */
    public val top: Double,
    /** The share of the top speed of each gait. */
    public val gaits: Map<String, Double>,
    /** The gait the input asks for now, or null to stand. */
    public val gait: String?,
    public val backwards: Boolean,
    /** How much the speed grows and shrinks in one tick. */
    public val accel: Double,
    public val brake: Double,
    /** The most the heading changes in one tick, in degrees. */
    public val turnRate: Double,
    /** The weight a harness pulls; 0 for none. */
    public val load: Double = 0.0,
    /** The gene `draft`: the strength of the pull. */
    public val draft: Double = 1.0,
    /** The heading a leash pulls to, in degrees, or null. */
    public val aim: Double? = null,
    public val flight: FlightSpec = FlightSpec(),
    public val grounded: Boolean = false,
    public val pitch: Double = 0.0,
    public val clearance: Double = Double.MAX_VALUE,
    public val landing: Boolean = false,
)

/** One way to move a mount: from its state, what the rider asks for and the context it gives the next state. */
public fun interface MovementController {
    public fun step(
        state: RideState,
        input: RideInput,
        context: RideContext,
    ): RideState
}

/** Riding of animals (R-RIDE-02 … R-RIDE-07, R-RIDE-11). Call it on the thread of the animal. */
@Suppress("TooManyFunctions")
public interface Riding {
    /** Override the species jump and gallop keys for this player. Null restores the species layout. */
    public fun layout(
        player: Player,
        gallop: String?,
        jump: String?,
    ) {}

    /** A successful feeding restores stamina. */
    public fun fed(animal: Animal) {}

    /** The player who steers [animal], or null. */
    public fun driver(animal: Animal): UUID?

    /** The seats of [animal] that are taken. */
    public fun riders(animal: Animal): List<UUID>

    /** The share 0…1 of the stamina that is left to the animal under a rider. */
    public fun stamina(animal: Animal): Double

    /** The reason [player] may not sit on [animal] now, one of [RideReasons], or null. */
    public fun check(
        animal: Animal,
        player: Player,
    ): String?

    /** Seats [player] on [animal]; the reason it did not happen, or null. */
    public fun mount(
        animal: Animal,
        player: Player,
    ): String?

    /** Takes everyone off [animal]. */
    public fun dismount(animal: Animal)

    /** Adds the controller [id]; a controller of the same id is replaced. */
    public fun register(
        id: String,
        controller: MovementController,
    )

    /**
     * Wraps the controller [id], whatever it is when it runs, like middleware: [decorator] gets the current one and
     * returns the one that replaces it. Lower [priority] wraps first, so the greater one has the last word.
     */
    public fun decorate(
        id: String,
        priority: Int = 0,
        decorator: (MovementController) -> MovementController,
    )

    /** The id of the controller that moves [animal] now, by the chain of R-RIDE-02; null when it is not moved. */
    public fun controllerOf(animal: Animal): String?

    /** Couple a nearby chest minecart to a harness, or pass null to detach. Weight is per full stack. */
    public fun hitch(
        animal: Animal,
        cart: StorageMinecart?,
        stackWeight: Double,
    ): Boolean = false

    /** The weight that the harness of [animal] pulls (R-RIDE-11). */
    public fun setLoad(
        animal: Animal,
        load: Double,
    )
}

/**
 * After all handlers run, a non-null [controller] takes precedence over the normal selection for [animal].
 * Leave it null to defer. [situation] is `ground`, `air`, `water`, `harness` or `leash`; [player] is the rider,
 * or null for a lead. Air can also mean a jump, so check the animal before selecting a flight controller.
 */
public class ControllerResolveEvent(
    animal: Animal,
    public val player: Player?,
    public val situation: String,
    public var controller: String? = null,
) : AnimalPostEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLER_LIST

    public companion object {
        @JvmField
        public val HANDLER_LIST: HandlerList = HandlerList()

        @JvmStatic
        public fun getHandlerList(): HandlerList = HANDLER_LIST
    }
}

/** [player] is about to sit on [animal] (R-RIDE-03). Cancel to keep them off. */
public class AnimalMountEvent(
    animal: Animal,
    public val player: Player,
) : AnimalPreEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLER_LIST

    public companion object {
        @JvmField
        public val HANDLER_LIST: HandlerList = HandlerList()

        @JvmStatic
        public fun getHandlerList(): HandlerList = HANDLER_LIST
    }
}

/** [player] left [animal] or was thrown off it. */
public class AnimalDismountEvent(
    animal: Animal,
    public val player: Player,
) : AnimalPostEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLER_LIST

    public companion object {
        @JvmField
        public val HANDLER_LIST: HandlerList = HandlerList()

        @JvmStatic
        public fun getHandlerList(): HandlerList = HANDLER_LIST
    }
}

/** The rider of [animal] changed what they ask for. */
public class AnimalInputEvent(
    animal: Animal,
    public val player: Player,
    public val input: RideInput,
) : AnimalPostEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLER_LIST

    public companion object {
        @JvmField
        public val HANDLER_LIST: HandlerList = HandlerList()

        @JvmStatic
        public fun getHandlerList(): HandlerList = HANDLER_LIST
    }
}
