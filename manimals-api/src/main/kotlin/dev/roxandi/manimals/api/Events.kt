package dev.roxandi.manimals.api

import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.event.Cancellable
import org.bukkit.event.Event
import org.bukkit.event.HandlerList

/**
 * The common part of every event about one animal. Concrete events extend [AnimalPreEvent] when they can be cancelled
 * or [AnimalPostEvent] when they only report what happened; they supply their own Bukkit handler list.
 */
public abstract class AnimalEvent(
    /** The animal the event is about. */
    public val animal: Animal,
) : Event(false)

/** An event published before a change; a handler may cancel it and keep the change from happening. */
public abstract class AnimalPreEvent(
    animal: Animal,
) : AnimalEvent(animal),
    Cancellable {
    private var cancelled: Boolean = false

    public override fun isCancelled(): Boolean = cancelled

    public override fun setCancelled(cancel: Boolean) {
        cancelled = cancel
    }
}

/** An event published after a change; it reports what happened and cannot be cancelled. */
public abstract class AnimalPostEvent(
    animal: Animal,
) : AnimalEvent(animal)

/**
 * An animal died (R-HLTH-04). It is published once, before the loot is rolled, and cannot be cancelled: the death has
 * already happened. A handler may read [animal] and change [cause] and [killer] for the loot providers.
 */
public class AnimalDeathEvent(
    animal: Animal,
    /** The reason of the death, one of [DeathCauses]. */
    public var cause: String,
    /** Who killed the animal, or null for a death without an attacker. */
    public val killer: Entity?,
    /** Where the animal died. */
    public val location: Location,
) : AnimalPostEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLER_LIST

    public companion object {
        @JvmField
        public val HANDLER_LIST: HandlerList = HandlerList()

        @JvmStatic
        public fun getHandlerList(): HandlerList = HANDLER_LIST
    }
}
