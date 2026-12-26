package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerIndex
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerRecord
import dev.roxandi.manimals.api.OwnerStatus
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap

private const val OFFLINE_CAPACITY = 128

/** One outstanding read per session. Offline buyers can retry without keeping a cache for every past player. */
internal class OwnerReads(
    private val index: () -> OwnerIndex?,
    private val runAsync: (() -> Unit) -> Unit,
    private val log: (String) -> Unit,
) {
    private val sessions = ConcurrentHashMap<UUID, OnlineAnimals>()
    private val active = ConcurrentHashMap<UUID, UUID>()
    private val online = mutableSetOf<UUID>()
    private val offline = linkedSetOf<UUID>()
    private var stopped = false

    fun join(owner: UUID) {
        synchronized(this) {
            online.add(owner)
            offline.remove(owner)
            sessions.remove(owner)
        }?.close()
        lookup(owner)
    }

    fun leave(owner: UUID) {
        synchronized(this) {
            online.remove(owner)
            sessions.remove(owner)
        }?.close()
    }

    fun close() {
        val old =
            synchronized(this) {
                stopped = true
                online.clear()
                offline.clear()
                active.clear()
                sessions.values.toList().also { sessions.clear() }
            }
        old.forEach { it.close() }
    }

    fun state(owner: UUID): OwnerRead {
        val previous = sessions[owner]?.state()
        if (previous != null && previous != OwnerRead.Unavailable && index()?.available() == true) return previous
        val current = lookup(owner)?.state() ?: OwnerRead.Unavailable
        return if (previous == OwnerRead.Unavailable || index()?.available() != true) OwnerRead.Unavailable else current
    }

    fun get(owner: UUID): CompletionStage<OwnerRead> =
        lookup(owner)?.result() ?: CompletableFuture.completedStage(OwnerRead.Unavailable)

    fun current(record: OwnerRecord): Boolean =
        sessions[record.entry.owner]?.revision(record.entry.id) == record.revision

    @Suppress("ReturnCount")
    private fun lookup(owner: UUID): OnlineAnimals? {
        val source = index() ?: return null
        val session = OnlineAnimals()
        val evicted =
            synchronized(this) {
                if (stopped) return null
                val old = sessions[owner]
                if (old != null && !old.retry(!source.available())) return old
                sessions[owner] = session
                if (owner !in online) offline.add(owner)
                if (offline.size > OFFLINE_CAPACITY) sessions.remove(offline.first().also(offline::remove)) else null
            }
        evicted?.close()
        runCatching {
            runAsync {
                if (sessions[owner] !== session) return@runAsync
                runCatching { source.of(owner) }
                    .onSuccess { rows ->
                        if (sessions[owner] === session && source.available()) {
                            session.loaded(rows, active)
                        } else {
                            session.close()
                        }
                    }.onFailure { failure -> fail(owner, session, failure) }
            }
        }.onFailure { fail(owner, session, it) }
        return session
    }

    private fun fail(
        owner: UUID,
        session: OnlineAnimals,
        failure: Throwable,
    ) {
        session.close()
        log("MAnimals: cannot read the owners index for $owner: ${failure.message}")
    }

    fun put(
        entry: OwnedAnimal,
        newOwner: Boolean,
    ) {
        if (active.put(entry.id, entry.owner) != entry.owner) {
            sessions.forEach { (id, session) -> if (id != entry.owner) session.remove(entry.id) }
        }
        sessions[entry.owner]?.put(entry, newOwner)
    }

    fun detached(
        id: UUID,
        status: OwnerStatus,
    ) {
        if (status == OwnerStatus.DECEASED) return remove(id)
        val owner = active.remove(id)
        if (owner != null) {
            sessions[owner]?.detached(id, status)
        } else if (status != OwnerStatus.UNLOADED) {
            sessions.values.forEach { it.detached(id, status) }
        }
    }

    fun remove(id: UUID) {
        active.remove(id)
        sessions.values.forEach { it.remove(id) }
    }
}
