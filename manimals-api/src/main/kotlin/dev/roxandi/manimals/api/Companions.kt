package dev.roxandi.manimals.api

import org.bukkit.Location
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.HandlerList
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

/** Persistent collection status. An unloaded body still occupies its active slot. */
public enum class CompanionStatus { ACTIVE, AT_HOME, DISMISSED, UNLOADED, UNKNOWN, DECEASED, RECOVERING, PENDING }

/** Immutable collection entry. [revision] identifies the last lifecycle change, not movement. */
public data class CompanionEntry(
    public val id: UUID,
    public val owner: UUID,
    @get:JvmName("getSpeciesId") public val species: NamespacedId,
    public val profile: String,
    public val status: CompanionStatus,
    public val revision: Long,
    public val readyAtTick: Long,
    public val variant: String?,
)

/** Completion of a collection query. An outstanding stage is loading; only Ready can report an empty list. */
public sealed interface CompanionRead {
    /** A point-in-time copy of the collection. */
    public class Ready(
        entries: List<CompanionEntry>,
    ) : CompanionRead {
        public val entries: List<CompanionEntry> = java.util.List.copyOf(entries)
    }

    /** The store or ownership index could not confirm the collection. */
    public data object Unavailable : CompanionRead
}

/** Only OK and REPLAYED confirm success. An uncertain commit requires reconciliation before retry. */
public enum class CompanionOutcome {
    OK,
    REPLAYED,
    CONFLICT,
    DENIED,
    UNAVAILABLE,
    STALE,
    BUSY,
    ACTIVE_LIMIT,
    COLLECTION_LIMIT,
    UNSAFE,
    CANCELLED,
    COOLDOWN,
    UNLOADED,
    UNCERTAIN,
}

/** [recall] carries the precise whistle result for an existing body. */
public data class CompanionResult(
    public val outcome: CompanionOutcome,
    public val id: UUID,
    public val recall: RecallResult? = null,
)

/**
 * Invoke on the player's owning thread. Never wait on a server thread. Completions may be inline;
 * reschedule world access and check the session again. A grant is a trusted shop/admin operation.
 * The key is unique server-wide and must identify one purchase, including retries.
 */
@Suppress("TooManyFunctions")
public interface Companions {
    /** True during a lifecycle reservation or dismissal check. Defer player mutations while true. */
    public fun changing(id: UUID): Boolean = false

    /** Account-level read for providers. Use [ActorSession.companions] for player-visible lists. */
    public fun getOwned(owner: UUID): CompletionStage<CompanionRead>

    /** Java shop entry point. Supply a qualified species ID such as `manimals:cat`. */
    public fun grant(
        player: Player,
        species: String,
        profile: String,
        key: String,
    ): CompletionStage<CompanionResult> =
        NamespacedId.parse(species)?.let { grant(player, it, profile, key) }
            ?: CompletableFuture.completedStage(CompanionResult(CompanionOutcome.DENIED, UUID.randomUUID()))

    public fun grant(
        player: Player,
        species: NamespacedId,
        profile: String,
        key: String,
    ): CompletionStage<CompanionResult>

    public fun adopt(
        player: Player,
        animal: UUID,
        profile: String,
    ): CompletionStage<CompanionResult>

    public fun activate(
        player: Player,
        animal: UUID,
    ): CompletionStage<CompanionResult>

    public fun dismiss(
        player: Player,
        animal: UUID,
    ): CompletionStage<CompanionResult>

    public fun recall(
        player: Player,
        animal: UUID,
    ): CompletionStage<CompanionResult>

    /** Both players must be online and local. Transfers a loaded companion in place. */
    public fun transfer(
        player: Player,
        animal: UUID,
        recipient: Player,
    ): CompletionStage<CompanionResult>

    /** Includes in-flight reservations. Legacy storage and bond mutations must defer while true. */
    public fun managed(animal: UUID): Boolean

    /** New collection slots reserved but not yet reflected in the ownership index. */
    public fun reserved(owner: UUID): Int

    /** True only when this animal accounts for one incoming slot in [owner]'s reservation count. */
    public fun reserved(
        owner: UUID,
        animal: UUID,
    ): Boolean = false
}

/** Optional extension of a module codec for atomically assigning a checkpointed or unbound companion. */
public interface CompanionSection<T : Any> : ModuleDataCodec<T> {
    /** Reject an inconsistent or unreadable prior bond by returning null. */
    public fun assign(
        value: T?,
        previous: UUID?,
        owner: UUID,
        trust: Double,
        tick: Long,
    ): T?
}

/** Built-in ownership integration, called on the player thread. */
public interface CompanionOwnership {
    /** Find a safe local landing for an unspawned body; return null on denial. */
    public fun landing(
        player: Player,
        body: Mob,
        animal: Animal,
    ): Location?

    /** Update the session view after a durable inactive grant or recovery. */
    public fun inactive(entry: OwnedAnimal)
}

/** Ownership of a collection entry changed, including the first grant. Never emitted on restore or replay. */
public class OwnershipChanged(
    public val id: UUID,
    public val previous: UUID?,
    public val owner: UUID,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}
