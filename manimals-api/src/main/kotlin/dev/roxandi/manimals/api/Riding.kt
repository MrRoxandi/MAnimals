package dev.roxandi.manimals.api

import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import java.util.UUID

/** Why a player may not sit on an animal; the key of the message `riding.<reason>`. */
public object RideReasons {
    public const val NOT_RIDEABLE: String = "not_rideable"
    public const val TOO_YOUNG: String = "too_young"
    public const val NOT_ALLOWED: String = "not_allowed"
    public const val NO_TRUST: String = "no_trust"
    public const val NO_SADDLE: String = "no_saddle"
    public const val FULL: String = "full"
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

/** Riding of animals (R-RIDE-03 … R-RIDE-07). Call it on the thread of the animal. */
public interface Riding {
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
