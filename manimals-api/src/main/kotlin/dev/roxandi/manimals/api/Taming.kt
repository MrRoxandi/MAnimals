package dev.roxandi.manimals.api

import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import java.util.UUID

/** The names a species writes in `taming:` (R-TAME-01). */
public object TamingMethods {
    public const val FEEDING: String = "feeding"
    public const val BREAKING: String = "breaking"
    public const val IMPRINTING: String = "imprinting"
    public const val CAPTURE: String = "capture"
    public const val PURCHASE: String = "purchase"

    /** Every method, in the order of the docs. */
    public val ALL: List<String> = listOf(FEEDING, BREAKING, IMPRINTING, CAPTURE, PURCHASE)
}

/** Why the trust of a tamed animal changed. */
public object BondReasons {
    public const val TAMED: String = "tamed"
    public const val CARE: String = "care"
    public const val HIT: String = "hit"
    public const val HUNGER: String = "hunger"
    public const val ABSENCE: String = "absence"
    public const val FLED: String = "fled"
    public const val RELEASED: String = "released"
    public const val ADDON: String = "addon"
}

/** Taming and trust of animals (R-TAME-01 … R-TAME-07). Call on the thread that owns the animal. */
public interface Taming {
    /** Compare and transfer a live bond. The new owner must pass the normal player limit. */
    public fun transfer(
        animal: Animal,
        previous: UUID,
        owner: UUID,
    ): Boolean = false

    /** The player the animal belongs to, or null for a wild animal. */
    public fun owner(animal: Animal): UUID?

    /** True only for a readable saved bond with no owner. Missing or unreadable data cannot confirm release. */
    public fun hasWildBond(animal: Animal): Boolean = false

    /** The trust of a tamed animal from 0 to 100; 0 for a wild one. */
    public fun trust(animal: Animal): Double

    /**
     * Tames [animal] for [player] by [method] with [trust] to start from. False when the species does not allow the
     * method, the animal is tamed already, or a handler of [AnimalTameEvent] cancelled it. `purchase` is for addons
     * that sell animals: the shop calls this after taking the money.
     */
    public fun tame(
        animal: Animal,
        player: UUID,
        method: String,
        trust: Double = 0.0,
    ): Boolean

    /** Tries to capture [animal] with a tool of [base] chance (R-TAME-04); [healthShare] is its health from 0 to 1. */
    public fun capture(
        animal: Animal,
        player: Player,
        base: Double,
        healthShare: Double,
    ): Boolean

    /** Adds [delta] to the trust of a tamed animal and returns the new value; a wild animal stays at 0. */
    public fun addTrust(
        animal: Animal,
        delta: Double,
        reason: String = BondReasons.ADDON,
    ): Double

    /** Makes the animal wild: the owner and the trust go, the genes and the journal stay (R-TAME-07). */
    public fun abandon(
        animal: Animal,
        reason: String = BondReasons.FLED,
    ): Boolean
}

/** [animal] is about to be tamed by [player]. Cancel to keep it wild. */
public class AnimalTameEvent(
    animal: Animal,
    public val player: UUID,
    public val method: String,
) : AnimalPreEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLER_LIST

    public companion object {
        @JvmField
        public val HANDLER_LIST: HandlerList = HandlerList()

        @JvmStatic
        public fun getHandlerList(): HandlerList = HANDLER_LIST
    }
}

/** The trust of a tamed animal changed from [before] to [after]; [reason] is one of [BondReasons]. */
public class AnimalBondChangeEvent(
    animal: Animal,
    public val before: Double,
    public val after: Double,
    public val reason: String,
) : AnimalPostEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLER_LIST

    public companion object {
        @JvmField
        public val HANDLER_LIST: HandlerList = HandlerList()

        @JvmStatic
        public fun getHandlerList(): HandlerList = HANDLER_LIST
    }
}

/** Successful change of owner, after the bond has been written. */
public class AnimalOwnershipTransfer(
    animal: Animal,
    public val previous: UUID,
    public val owner: UUID,
) : AnimalPostEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLERS

    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Cancellable attempt to lead an owned animal away without its passport. */
public class AnimalTheftEvent(
    animal: Animal,
    public val player: UUID,
) : AnimalPreEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLERS

    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}
