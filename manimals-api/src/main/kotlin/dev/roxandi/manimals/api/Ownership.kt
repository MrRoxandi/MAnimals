package dev.roxandi.manimals.api

import org.bukkit.entity.Player
import java.util.UUID

/** What a player can be allowed to do with an animal that is not theirs (R-OWN-01). The owner can do all of it. */
public object AccessRights {
    public const val FEED: String = "feed"
    public const val RIDE: String = "ride"
    public const val MILK: String = "milk"
    public const val BREED: String = "breed"
    public const val SLAUGHTER: String = "slaughter"
    public const val MANAGE: String = "manage"

    /** Every right. */
    public val ALL: Set<String> = linkedSetOf(FEED, RIDE, MILK, BREED, SLAUGHTER, MANAGE)
}

/** One tamed animal of the owners index (R-OWN-05): who owns it and where it was last seen. */
public data class OwnedAnimal(
    public val id: UUID,
    public val owner: UUID,
    public val species: NamespacedId,
    public val name: String?,
    public val world: UUID?,
    public val x: Double,
    public val y: Double,
    public val z: Double,
    public val since: Long,
)

/** The owners index kept in the database. Writes are queued and never block the caller; reads see earlier writes. */
public interface OwnerIndex {
    /** Adds or replaces the entry of [OwnedAnimal.id]. */
    public fun put(entry: OwnedAnimal)

    /** Queue a position/name update preserving the original ownership timestamp. */
    public fun position(entry: OwnedAnimal): Unit = put(entry)

    /** Removes the animal from the index. */
    public fun remove(animal: UUID)

    /** The animals of [owner], oldest first. */
    public fun of(owner: UUID): List<OwnedAnimal>

    /** The entry of [animal], or null when it has no owner. */
    public fun get(animal: UUID): OwnedAnimal?
}

/** Players that a family or a group gives access to; the bridge of the plugin that knows the group implements it. */
public interface AccessGroupProvider : RegistryEntry {
    /** The players who share the animals of [owner]: a family, for example. */
    public fun members(owner: UUID): Set<UUID>
}

/** Owners, access, limits and release of tamed animals (R-OWN-01, R-OWN-02, R-OWN-04, R-OWN-05). */
public interface Ownership {
    /** Whether [player] may do [right] with [animal]: the owner, a granted player or a member of a group. */
    public fun can(
        animal: Animal,
        player: UUID,
        right: String,
    ): Boolean

    /** The rights granted to other players. */
    public fun access(animal: Animal): Map<UUID, Set<String>>

    /** Grants [rights] to [player]; false when the animal has no owner or no right is known. */
    public fun grant(
        animal: Animal,
        player: UUID,
        rights: Set<String>,
    ): Boolean

    /** Takes the access of [player] away. */
    public fun revoke(
        animal: Animal,
        player: UUID,
    ): Boolean

    /** Makes the animal wild: no owner, no access; genes and journal stay (R-OWN-04). */
    public fun release(animal: Animal): Boolean

    /** Gives the animal a name, or removes it with null. */
    public fun rename(
        animal: Animal,
        name: String?,
    ): Boolean

    /** The animals of [player] from the owners index. */
    public fun owned(player: UUID): List<OwnedAnimal>

    /** How many animals [player] may own (R-OWN-02). */
    public fun limit(player: Player): Int

    /** Adds a group provider such as a family. */
    public fun addGroups(provider: AccessGroupProvider)

    /**
     * Calls the animal to [player]: loads its chunk from the index if needed and teleports it. [done] gets the
     * result on the thread that owns the player.
     */
    public fun summon(
        animal: UUID,
        player: Player,
        done: (Boolean) -> Unit = {},
    )
}
