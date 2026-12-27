package dev.roxandi.manimals.api

import org.bukkit.entity.Player
import org.bukkit.event.HandlerList
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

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

/** Last confirmed observation. A missing body alone is never evidence of death or storage. */
public enum class OwnerStatus { ACTIVE, STORED, UNLOADED, UNKNOWN, DECEASED }

/** [revision] is an opaque in-process token. Recheck it and the live bond before acting. */
public data class OwnerRecord(
    public val entry: OwnedAnimal,
    public val status: OwnerStatus,
    public val revision: Long,
)

/** Only a successful query can produce an empty collection. */
public sealed interface OwnerRead {
    /** A query is pending. Use [Ownership.getOwned] to await it without blocking. */
    public data object Loading : OwnerRead

    /** An immutable snapshot of the owner's animals, oldest first. */
    public class Ready(
        list: List<OwnerRecord>,
    ) : OwnerRead {
        public val list: List<OwnerRecord> = java.util.List.copyOf(list)
    }

    /** No reliable count is available. The caller must defer ownership changes. */
    public data object Unavailable : OwnerRead
}

/** Notifications on the body thread for indexes backed by live animal data. */
public interface OwnershipLifecycle {
    public fun bound(animal: Animal)

    public fun detached(
        animal: UUID,
        status: OwnerStatus,
    )
}

/** The owners index kept in the database. Writes are queued; blocking reads are for worker threads only. */
public interface OwnerIndex {
    /** False after a failed write until reconciliation succeeds. Does not perform I/O. */
    public fun available(): Boolean = true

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
@Suppress("TooManyFunctions")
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

    /** Legacy cache view. An empty list may also mean loading or unavailable. Prefer [ownedState]. */
    public fun owned(player: UUID): List<OwnedAnimal>

    /** Starts a cold read without waiting. Legacy implementations supply unversioned snapshots. */
    public fun ownedState(player: UUID): OwnerRead =
        OwnerRead.Ready(owned(player).map { OwnerRecord(it, OwnerStatus.UNKNOWN, 0) })

    /**
     * Joins the queued read. Completion may run on a worker; schedule world access on the owning thread.
     * Providers without asynchronous reads return Unavailable.
     */
    public fun getOwned(player: UUID): CompletionStage<OwnerRead> =
        CompletableFuture.completedFuture(OwnerRead.Unavailable)

    /** How many animals [player] may own (R-OWN-02). */
    public fun limit(player: Player): Int

    /** Adds a group provider such as a family. */
    public fun addGroups(provider: AccessGroupProvider)

    /** Compatibility entry point. The built-in service reports true only for [RecallResult.RECALLED]. */
    public fun summon(
        animal: UUID,
        player: Player,
        done: (Boolean) -> Unit = {},
    )

    /**
     * Manual same-world recall of a loaded body. Invoke on [player]'s thread; [done] runs there once and may
     * run inline. Implementations without safe recall fail closed. Never loads chunks or materializes animals.
     */
    public fun recall(
        animal: UUID,
        player: Player,
        done: (RecallResult) -> Unit,
    ): Unit = done(RecallResult.UNAVAILABLE)
}

/** Final result of a manual [Ownership.recall]. Only [RECALLED] means the existing body moved. */
public enum class RecallResult {
    RECALLED,
    UNAVAILABLE,
    DENIED,
    LOW_TRUST,
    WRONG_WORLD,
    OUT_OF_RANGE,
    COOLDOWN,
    BUSY,
    REGION_DENIED,
    UNSAFE,
    CANCELLED,
    STALE,
    FAILED,
}

/** Manual recall by [player], before moving the body. The destination is immutable; cancel to veto it. */
public class AnimalRecallEvent(
    animal: Animal,
    public val owner: UUID,
    public val player: UUID,
    public val world: UUID,
    public val x: Double,
    public val y: Double,
    public val z: Double,
) : AnimalPreEvent(animal) {
    override fun getHandlers(): HandlerList = HANDLER_LIST

    public companion object {
        @JvmField
        public val HANDLER_LIST: HandlerList = HandlerList()

        @JvmStatic
        public fun getHandlerList(): HandlerList = HANDLER_LIST
    }
}
