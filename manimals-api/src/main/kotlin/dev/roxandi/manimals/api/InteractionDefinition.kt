package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef
import org.bukkit.event.HandlerList
import java.util.UUID

/** One main-hand click route from the current content revision. Emote is a localization key. */
public class InteractionDefinition(
    public val profile: String,
    public val gesture: String,
    public val item: ItemRef,
    public val action: String,
    public val permission: String?,
    public val zone: String?,
    public val cooldownTicks: Long?,
    public val emote: String,
)

/** Cancellable before a configured gesture. Clinic and shelter integrations can veto on the animal thread. */
public class AnimalInteractionEvent(
    animal: Animal,
    public val actor: UUID,
    public val definition: InteractionDefinition,
    public val zone: String,
) : AnimalPreEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}
