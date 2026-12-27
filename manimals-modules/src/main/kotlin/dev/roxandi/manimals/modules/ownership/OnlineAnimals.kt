package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerRecord
import dev.roxandi.manimals.api.OwnerStatus
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.atomic.AtomicLong

private val revisions = AtomicLong()

/** Changes made while the join query is running take precedence over its snapshot. */
internal class OnlineAnimals {
    private val entries = linkedMapOf<UUID, OwnerRecord>()
    private val removed = mutableSetOf<UUID>()
    private var pending: CompletableFuture<OwnerRead>? = CompletableFuture()
    private var failed = false

    @Synchronized
    fun retry(unavailable: Boolean): Boolean = failed || (pending == null && unavailable)

    @Synchronized
    fun revision(id: UUID): Long? = entries[id]?.revision

    @Synchronized
    fun state(): OwnerRead =
        when {
            failed -> OwnerRead.Unavailable
            pending != null -> OwnerRead.Loading
            else -> OwnerRead.Ready(entries.values.sortedBy { it.entry.since })
        }

    @Synchronized
    fun result(): CompletionStage<OwnerRead> =
        pending?.minimalCompletionStage() ?: CompletableFuture.completedStage(state())

    fun loaded(
        snapshot: List<OwnedAnimal>,
        active: Map<UUID, UUID> = emptyMap(),
    ) {
        val completion: CompletableFuture<OwnerRead>
        val result: OwnerRead
        synchronized(this) {
            completion = pending ?: return
            for (row in snapshot) {
                if (row.id in removed) continue
                val current = entries[row.id]
                val status = if (active[row.id] == row.owner) OwnerStatus.ACTIVE else OwnerStatus.UNKNOWN
                entries[row.id] =
                    current?.copy(entry = current.entry.copy(since = row.since))
                        ?: OwnerRecord(row, status, revisions.incrementAndGet())
            }
            removed.clear()
            pending = null
            result = state()
        }
        completion.complete(result)
    }

    fun close() {
        val completion =
            synchronized(this) {
                failed = true
                pending.also { pending = null }
            }
        completion?.complete(OwnerRead.Unavailable)
    }

    @Synchronized
    fun put(
        entry: OwnedAnimal,
        newOwner: Boolean,
    ) {
        if (pending != null && newOwner) removed += entry.id
        val since = if (newOwner) entry.since else entries[entry.id]?.entry?.since ?: entry.since
        entries[entry.id] = OwnerRecord(entry.copy(since = since), OwnerStatus.ACTIVE, revisions.incrementAndGet())
    }

    @Synchronized
    fun remove(id: UUID) {
        if (pending != null) removed += id
        entries.remove(id)
    }

    @Synchronized
    fun detached(
        id: UUID,
        status: OwnerStatus,
    ) {
        val record = entries[id] ?: return
        entries[id] = record.copy(status = status, revision = revisions.incrementAndGet())
    }
}
