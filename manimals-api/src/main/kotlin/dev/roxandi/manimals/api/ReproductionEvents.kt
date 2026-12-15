package dev.roxandi.manimals.api

import org.bukkit.Location
import org.bukkit.event.Cancellable
import org.bukkit.event.Event
import org.bukkit.event.HandlerList
import java.util.UUID

/** Before two animals conceive. Cancel to deny breeding, for example in a protected region. */
public class AnimalBreedEvent(
    public val dam: Animal,
    public val sire: Animal,
    public val location: Location,
    public val species: NamespacedId,
) : Event(),
    Cancellable {
    private var cancelled: Boolean = false

    override fun isCancelled(): Boolean = cancelled

    override fun setCancelled(cancel: Boolean) {
        cancelled = cancel
    }

    override fun getHandlers(): HandlerList = HANDLERS

    public companion object {
        private val HANDLERS: HandlerList = HandlerList()

        /** The Bukkit handler list for this event. */
        @JvmStatic
        public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Birth or hatching of a conceived animal. */
public class AnimalBirthEvent(
    public val newborn: Animal,
    public val parents: Parents,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Before the animal is spawned. Extensions may replace inherited values or cancel the spawn. */
    public class Pre(
        public val species: NamespacedId,
        public val parents: Parents,
        public val location: Location,
        public var offspring: Offspring,
    ) : Event(),
        Cancellable {
        private var cancelled: Boolean = false

        override fun isCancelled(): Boolean = cancelled

        override fun setCancelled(cancel: Boolean) {
            cancelled = cancel
        }

        override fun getHandlers(): HandlerList = HANDLERS

        public companion object {
            private val HANDLERS: HandlerList = HandlerList()

            /** The Bukkit handler list for this event. */
            @JvmStatic
            public fun getHandlerList(): HandlerList = HANDLERS
        }
    }

    public companion object {
        private val HANDLERS: HandlerList = HandlerList()

        /** The Bukkit handler list for this event. */
        @JvmStatic
        public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** The imprint of a newborn. Ownership only applies to species which allow imprinting as a taming method. */
public data class Imprint(
    public val player: UUID,
    public val trust: Double,
    public val owner: Boolean,
)

/** Reproduction operations for plugins. Call on the thread that owns the participating animals. */
public interface Reproduction {
    /** Requests conception. [result] runs on the animals' owning thread after eligibility is checked. */
    public fun breed(
        first: Animal,
        second: Animal,
        result: (Boolean) -> Unit = {},
    )

    /** Sterilises an animal if it can breed and is not pregnant. */
    public fun castrate(animal: Animal): Boolean

    /** The imprint of [animal], if it hatched near a player. */
    public fun imprint(animal: Animal): Imprint?

    /** Hunger decay multiplier of a pregnant animal; one for all other animals. */
    public fun hungerMultiplier(animal: Animal): Double
}
