package dev.roxandi.manimals.core.animal

import org.bukkit.entity.Entity
import java.util.UUID

/** Paper-thread queue. Only a returning resident with its original body may take a wake turn. */
internal class ResidentWakeups(
    private val release: (UUID) -> Unit = {},
    private val resident: (UUID, Entity) -> Boolean,
) {
    private class Pending(
        val body: Entity,
        val id: UUID,
        val resume: (Long) -> Unit,
        var protectedUntil: Long,
    )

    private val pending = linkedMapOf<UUID, Pending>()
    val size get() = pending.size

    fun defer(
        body: Entity,
        id: UUID,
        resume: (Long) -> Unit,
    ): Boolean {
        if (!resident(id, body)) return false
        val deadline = find(body)?.takeIf { it.id == id }?.protectedUntil ?: Long.MIN_VALUE
        pending[body.uniqueId] = Pending(body, id, resume, deadline)
        return true
    }

    private fun find(body: Entity) = pending[body.uniqueId]?.takeIf { it.body === body }

    fun pendingId(body: Entity): UUID? = find(body)?.id

    // A lookup can register a frozen body before its queued restore runs.
    fun takeProtection(
        body: Entity,
        id: UUID,
    ): Long? {
        val queued = find(body) ?: return null
        discard(body.uniqueId)
        return queued.protectedUntil.takeIf { queued.id == id }
    }

    fun protect(
        body: Entity,
        until: Long,
    ) {
        find(body)?.protectedUntil = until
    }

    fun cancel(body: Entity) {
        if (pendingId(body) != null) discard(body.uniqueId)
    }

    // Explicit forget publishes no death event, and a cold body has no dematerialization event.
    fun forgotten(
        id: UUID,
        body: Entity,
    ) {
        if (resident(id, body)) release(id)
    }

    fun discard(bodyId: UUID) {
        pending.remove(bodyId)
    }

    fun clear() = pending.clear()

    fun runOne() {
        val next = pending.values.firstOrNull() ?: return
        val body = next.body
        discard(body.uniqueId)
        if (!body.isValid || body.isDead || !body.location.isChunkLoaded) return
        if (resident(next.id, body)) next.resume(next.protectedUntil)
    }
}
