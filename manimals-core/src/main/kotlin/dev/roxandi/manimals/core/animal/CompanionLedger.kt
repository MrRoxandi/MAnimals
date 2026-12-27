package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.CompanionOutcome
import dev.roxandi.manimals.api.CompanionResult
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.db.CompanionDeath
import dev.roxandi.manimals.core.db.Database
import dev.roxandi.manimals.core.db.OwnerChange
import dev.roxandi.manimals.core.db.PetRow
import dev.roxandi.manimals.core.db.PetState
import dev.roxandi.manimals.core.db.SqlCompanions
import dev.roxandi.manimals.core.db.applyChange
import dev.roxandi.manimals.core.db.indexedOwner
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap

internal class PetChange(
    val before: PetRow?,
    val next: PetRow,
    val newSlot: Boolean,
    val snapshot: ByteArray? = null,
    val projection: OwnedAnimal? = null,
    val sourceProfile: String? = null,
    val confirmed: () -> Unit = {},
    val perform: PetChange.() -> CompanionOutcome,
) {
    val pending = next.copy(state = PetState.PENDING)
    val expectedOwner = before?.owner ?: next.owner.takeUnless { newSlot }
    var started = false
    var assigned = false
    var restoreInactive: (() -> Unit)? = null
    var products: MutableList<() -> Unit>? = null
        private set

    // Binding runs catch-up before the last placement checks. Rollback keeps the original timer snapshot.
    fun deliverOnAdmission(place: () -> Boolean): Boolean {
        val deliveries = mutableListOf<() -> Unit>()
        products = deliveries
        try {
            if (!place()) return false
        } finally {
            products = null
        }
        deliveries.forEach { it() }
        return true
    }

    @Volatile
    var written = false
}

/** Only metadata is resident. The DB writer serializes compare-and-set with owner-index writes. */
internal class CompanionLedger(
    private val core: MAnimalsCore,
    private val database: Database,
    private val log: (String) -> Unit,
) {
    val table = SqlCompanions(database)
    val rows = ConcurrentHashMap<UUID, PetRow>()
    val pending = ConcurrentHashMap<UUID, PetChange>()
    val deaths = Deaths()
    private val requests = ConcurrentHashMap<CompletableFuture<*>, () -> Unit>()
    val loaded = CompletableFuture<Boolean>()

    @Volatile
    var ready = false
        private set

    @Volatile
    var closed = false
        private set

    init {
        database.writer.submit {
            runCatching {
                deaths.load()
                ready = true
            }.onFailure { log("Companion collection unavailable: $it") }
            loaded.complete(ready)
        }
    }

    inner class Deaths {
        private val waiting = ConcurrentHashMap<UUID, UUID>()
        private val recovery = database.deathRecovery

        fun load() {
            recovery.load { death ->
                if (!commit(death, replay = true)) {
                    waiting[death.next.id] = death.next.owner
                    rows[death.next.id] = death.next.copy(state = PetState.PENDING)
                }
            }
            database.onWriter { table.all() }.forEach { row ->
                rows[row.id] = if (waiting.containsKey(row.id)) row.copy(body = null, state = PetState.PENDING) else row
            }
        }

        fun unconfirmed(
            owner: UUID,
            owned: List<PetRow>,
        ): Boolean = waiting.containsValue(owner) || owned.any { waiting.containsKey(it.id) }

        fun record(
            death: CompanionDeath,
            confirmed: () -> Unit,
        ) {
            val id = death.next.id
            val pending = death.next.copy(state = PetState.PENDING)
            waiting[id] = death.next.owner
            rows[id] = pending
            database.writer.submit {
                if (commit(death, replay = false) && !closed) {
                    core.scheduler.runGlobal {
                        if (!closed && rows.replace(id, pending, death.next)) {
                            waiting.remove(id)
                            confirmed()
                        }
                    }
                }
            }
        }

        private fun commit(
            death: CompanionDeath,
            replay: Boolean,
        ): Boolean {
            val id = death.next.id
            val saved =
                replay ||
                    runCatching { recovery.save(death) }
                        .onFailure { log("Cannot journal companion death for $id: $it") }
                        .isSuccess
            return runCatching {
                database.onWriter { death.commit(table) }
                if (saved) recovery.clear(id)
            }.onFailure { log("Companion death unconfirmed for $id; check companion-deaths-pending: $it") }.isSuccess
        }
    }

    fun <T> watch(
        future: CompletableFuture<T>,
        fallback: T,
    ): CompletionStage<T> {
        requests[future] = { future.complete(fallback) }
        future.whenComplete { _, _ -> requests.remove(future) }
        if (closed) future.complete(fallback)
        return future.minimalCompletionStage()
    }

    fun <T> sql(
        work: () -> T,
        done: (Result<T>) -> Unit,
    ) {
        table.submit(work) { result ->
            if (!closed) core.scheduler.runGlobal { if (!closed) done(result) }
        }
    }

    fun close() {
        closed = true
        loaded.complete(false)
        pending.values.filterNot { it.started }.forEach(::rollback)
        requests.values.forEach { it() }
    }

    fun rollback(change: PetChange) {
        table.submit({ if (change.written) check(undo(change)) }) { it.onFailure { error(change, it) } }
    }

    fun occupied(owner: UUID): Int {
        val active = rows.values.filter { it.owner == owner && it.state.occupies() }.mapTo(mutableSetOf()) { it.id }
        pending.values.forEach { if (it.next.owner == owner && it.next.state.occupies()) active.add(it.next.id) }
        return active.size
    }

    fun reserve(
        change: PetChange,
        result: CompletableFuture<CompanionResult>,
    ) {
        val id = change.next.id
        if (pending.putIfAbsent(id, change) != null) {
            result.complete(CompanionResult(CompanionOutcome.BUSY, id))
            return
        }
        database.record(id) { writeReservation(change, result) }
    }

    private fun writeReservation(
        change: PetChange,
        result: CompletableFuture<CompanionResult>,
    ) {
        val id = change.next.id
        table.submit({
            check(core.ownerIndex()?.available() == true)
            check(indexedOwner(id) == change.expectedOwner)
            table.replace(change.before, change.pending, change.snapshot)
        }) { written ->
            change.written = written.getOrNull() == true
            if (!closed) {
                core.scheduler.runGlobal {
                    if (closed) return@runGlobal
                    if (!change.written) {
                        written.exceptionOrNull()?.let { log("Cannot reserve companion $id: $it") }
                        pending.remove(id, change)
                        result.complete(CompanionResult(CompanionOutcome.UNAVAILABLE, id))
                    } else if (pending[id] !== change) {
                        result.complete(CompanionResult(CompanionOutcome.STALE, id))
                    } else {
                        perform(change, result)
                    }
                }
            }
        }
    }

    private fun perform(
        change: PetChange,
        result: CompletableFuture<CompanionResult>,
    ) {
        val next = change.next
        change.started = true
        val outcome =
            change.runCatching(change.perform).getOrElse {
                error(change, it)
                CompanionOutcome.UNCERTAIN
            }
        if (outcome == CompanionOutcome.UNCERTAIN || pending[next.id] !== change) {
            finish(change, CompanionOutcome.UNCERTAIN, result)
            return
        }
        sql({
            if (outcome == CompanionOutcome.OK) {
                check(table.replace(change.pending, next.copy(revision = next.revision + 1)))
                change.projection?.let { applyChange(OwnerChange(next.id, it, true), verify = true) }
                check(indexedOwner(next.id) == next.owner && core.ownerIndex()?.available() == true)
            } else {
                if (change.restoreInactive != null) {
                    check(indexedOwner(next.id) == change.expectedOwner && core.ownerIndex()?.available() == true)
                }
                check(undo(change))
            }
        }) { saved ->
            saved.onFailure { error(change, it) }
            finish(change, if (saved.isSuccess) outcome else CompanionOutcome.UNCERTAIN, result)
        }
    }

    private fun undo(change: PetChange): Boolean =
        if (change.before == null) table.discard(change.pending) else table.replace(change.pending, change.before)

    private fun finish(
        change: PetChange,
        outcome: CompanionOutcome,
        result: CompletableFuture<CompanionResult>,
    ) {
        val id = change.next.id
        if (pending.remove(id, change)) {
            if (outcome == CompanionOutcome.UNCERTAIN) {
                rows[id] = change.pending
            } else if (outcome == CompanionOutcome.OK) {
                rows[id] = change.next.copy(revision = change.next.revision + 1)
                runCatching(change.confirmed).onFailure { error(change, it) }
            } else {
                change.restoreInactive?.let { runCatching(it).onFailure { error(change, it) } }
            }
            result.complete(CompanionResult(outcome, id))
        } else {
            result.complete(CompanionResult(CompanionOutcome.UNCERTAIN, id))
        }
    }

    private fun error(
        change: PetChange,
        failure: Throwable,
    ) {
        log("Check companion ${change.next.id}, revision ${change.next.revision}: $failure")
    }
}

internal fun PetState.occupies(): Boolean = this == PetState.ACTIVE || this == PetState.PENDING
