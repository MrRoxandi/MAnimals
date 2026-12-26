package dev.roxandi.manimals.api

import org.bukkit.entity.Player

/** Why a skin was refused; the key of the message `animals.skin.<reason>`. */
public object SkinReasons {
    public const val UNKNOWN: String = "unknown"
    public const val NOT_OWNED: String = "not_owned"
    public const val TAGS: String = "tags"
    public const val NOT_ALLOWED: String = "not_allowed"
}

/** Tells which skins a player has from outside, such as a shop or a rank plugin (R-SKIN-02). */
public fun interface SkinProvider {
    /** The ids of the skins of [species] that [player] has. */
    public fun skins(
        player: Player,
        species: NamespacedId,
    ): Set<String>
}

/** The skins of animals (R-SKIN-01 … R-SKIN-03). */
public interface Skins {
    /** The skins [player] may put on [animal]: those of its species that the player or the animal owns. */
    public fun available(
        animal: Animal,
        player: Player,
    ): Set<String>

    /** Puts [skin], or the plain look for null, on [animal]; the reason it was refused, or null when done. */
    public fun set(
        animal: Animal,
        player: Player,
        skin: String?,
    ): String?

    /** Gives [player] the skin of [species] for every animal of it (R-SKIN-02). */
    public fun grant(
        player: Player,
        species: NamespacedId,
        skin: String,
    ): Boolean

    /** Gives [animal] the skin, which stays with it when it changes owner (R-SKIN-02). */
    public fun grant(
        animal: Animal,
        skin: String,
    ): Boolean

    /**
     * Unlocks a skin on this individual until the exclusive [MAnimals.gameTick] deadline.
     * Repeating an earlier deadline cannot shorten a grant. Older providers return false.
     */
    public fun grantUntil(
        animal: Animal,
        skin: String,
        expiresAtTick: Long,
    ): Boolean = false

    /** Check the selected coat on the body's owning thread when simulation is paused or disabled. */
    public fun expireTrials(animal: Animal) {}

    /** Adds a source of player skins. */
    public fun addProvider(provider: SkinProvider)
}
