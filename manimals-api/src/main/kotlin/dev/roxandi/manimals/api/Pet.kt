package dev.roxandi.manimals.api

import java.util.UUID

/** The names of the commands that an owner gives an animal; the behavior receives them as `command{name}`. */
public object PetCommands {
    public const val FOLLOW: String = "follow"
    public const val STAY: String = "stay"
    public const val SIT: String = "sit"
    public const val HOME: String = "home"
    public const val GUARD: String = "guard"

    /** Every command in the order a list shows them. */
    public val ALL: List<String> = listOf(FOLLOW, STAY, SIT, HOME, GUARD)
}

/** Commands to a tame animal by the trust it has in its owner (R-TAME-06). */
public interface Pet {
    /** The commands that [animal] obeys now, by its trust. */
    public fun available(animal: Animal): Set<String>

    /** Gives [name] to [animal] for [player], who must manage it. False when not allowed or not obeyed yet. */
    public fun command(
        animal: Animal,
        player: UUID,
        name: String,
    ): Boolean
}
