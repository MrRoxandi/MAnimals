package dev.roxandi.manimals.api

import java.util.UUID

/** Persistent social memory. Call on the animal's thread. */
public interface AnimalMemory {
    /** A stranger starts at zero; attitudes range from -1 to 1. */
    public fun attitude(
        animal: Animal,
        player: UUID,
    ): Double

    /** Called after the animal accepts food from a player's hand. */
    public fun fed(
        animal: Animal,
        player: UUID,
    )

    /** The model bone names of the animal's permanent scars. */
    public fun scars(animal: Animal): Set<String>

    /** Run [action] off cooldown; only a success earns affection and starts a cooldown. */
    public fun care(
        animal: Animal,
        player: UUID,
        action: () -> Boolean,
    ): Boolean
}
