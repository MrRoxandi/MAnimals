package dev.roxandi.manimals.modules.taming.domain

import java.util.UUID

internal enum class Hold { HOLDING, READY, COOLDOWN }

/** R-TAME-03: a single player per live animal. A null actor is a cooldown with no transferable progress. */
internal class BreakingSessions {
    private data class Attempt(
        val actor: UUID?,
        val body: Int,
        val at: Long,
        val count: Int,
    )

    private val attempts = linkedMapOf<UUID, Attempt>()

    @Synchronized
    fun hold(
        animal: UUID,
        actor: UUID,
        body: Int,
        now: Long,
        window: Long,
        required: Int,
    ): Hold {
        // Refresh at the tail so expired entries can be dropped without scanning every active animal.
        while (attempts.isNotEmpty() && now - attempts.firstEntry().value.at > window) attempts.pollFirstEntry()
        val previous = attempts[animal]?.takeIf { now - it.at in 0..window }
        if (previous != null && previous.actor == null && now - previous.at < window.coerceAtLeast(1)) {
            return Hold.COOLDOWN
        }
        val count = if (previous?.actor == actor && previous.body == body) previous.count + 1 else 1
        attempts.remove(animal)
        return if (count < required) {
            attempts[animal] = Attempt(actor, body, now, count)
            Hold.HOLDING
        } else {
            // Consume before calling listeners. A successful tame removes the cooldown.
            attempts[animal] = Attempt(null, body, now, 0)
            Hold.READY
        }
    }

    @Synchronized
    fun interrupt(
        animal: UUID,
        actor: UUID,
    ) {
        if (attempts[animal]?.actor == actor) attempts.remove(animal)
    }

    @Synchronized
    fun quit(actor: UUID) {
        attempts.values.removeIf { it.actor == actor }
    }

    @Synchronized
    fun forget(animal: UUID) {
        attempts.remove(animal)
    }

    @Synchronized
    fun clear() = attempts.clear()
}
