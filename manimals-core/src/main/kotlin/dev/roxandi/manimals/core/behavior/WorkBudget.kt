package dev.roxandi.manimals.core.behavior

import java.util.UUID

/** Reserve the next turn for older requests. Tickets contain no body, destination or callback. */
internal class WorkBudget(
    private val limit: Int,
) {
    private val waiting = linkedSetOf<UUID>()
    private val reserved = mutableSetOf<UUID>()
    private var tick = Long.MIN_VALUE
    private var used = 0
    var served = 0L
        private set
    var deferred = 0L
        private set
    val pending get() = waiting.size + reserved.size

    @Synchronized
    fun reservations(): List<UUID> = reserved.toList()

    @Synchronized
    fun advance(
        now: Long,
        priority: List<UUID> = emptyList(),
        eligible: (UUID) -> Boolean = { true },
    ) {
        if (now <= tick) return
        reserved.clear()
        if (now - tick == 1L) {
            for (id in priority) {
                if (reserved.size == limit) break
                waiting.remove(id)
                reserved += id
            }
            val queue = waiting.iterator()
            while (queue.hasNext() && reserved.size < limit) {
                val id = queue.next()
                if (!eligible(id)) continue
                reserved += id
                queue.remove()
            }
        } else {
            waiting.clear()
        }
        used = 0
        tick = now
    }

    @Synchronized
    fun take(
        now: Long,
        id: UUID,
    ): Boolean {
        advance(now)
        if (now != tick || (!reserved.remove(id) && used + reserved.size >= limit)) {
            if (waiting.size < MAX_PENDING) waiting += id
            deferred++
            return false
        }
        served++
        used++
        return true
    }

    private companion object {
        const val MAX_PENDING = 4096
    }
}
