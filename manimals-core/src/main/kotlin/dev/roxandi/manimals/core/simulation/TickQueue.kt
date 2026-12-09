package dev.roxandi.manimals.core.simulation

private const val NANOS_PER_MILLI = 1_000_000.0

/**
 * The round-robin queue of the animals for the server ticks (R-SIM-04). An animal is due when `every` ticks passed
 * since it was served. A due animal that the budget has no room for is passed over and keeps its place in line. An
 * animal passed over [BudgetSettings.maxSkip] times is served whatever the budget says, so no due animal is passed
 * over more than that many times, whatever the number of animals. Served animals go to the back of the queue.
 * [nanos] is the clock of the budget.
 */
public class TickQueue<K : Any>(
    private val nanos: () -> Long,
) {
    private class Entry(
        /** The tick of the last serve; null when the animal was never served and is due at once. */
        var last: Long?,
    ) {
        var passed: Long = 0
    }

    private val entries = LinkedHashMap<K, Entry>()

    /** Nanoseconds the last [tick] spent deciding what to serve and serving it. */
    public var lastNanos: Long = 0
        private set

    public val size: Int get() = entries.size

    public fun add(key: K) {
        entries.putIfAbsent(key, Entry(null))
    }

    public fun remove(key: K) {
        entries.remove(key)
    }

    public fun clear() {
        entries.clear()
    }

    /**
     * Serves the due animals of tick [now] in queue order, while the budget allows, and returns how many were served.
     * Overdue animals come first and are served regardless of the budget. [every] tells how many ticks an animal
     * waits between two serves.
     */
    public fun tick(
        now: Long,
        budget: BudgetSettings,
        every: (K) -> Long,
        serve: (K) -> Unit,
    ): Int {
        val start = nanos()
        val maxNanos = (budget.maxMillis * NANOS_PER_MILLI).toLong()
        val due = entries.keys.filter { key -> isDue(entries.getValue(key), now, every(key)) }
        var served = 0
        // A stable sort puts the overdue animals first and keeps the queue order within each group.
        for (key in due.sortedByDescending { entries.getValue(it).passed >= budget.maxSkip }) {
            val entry = entries[key] ?: continue
            val overdue = entry.passed >= budget.maxSkip
            if (!overdue && (served >= budget.maxAnimals || nanos() - start >= maxNanos)) {
                entry.passed++
            } else {
                serve(key)
                served++
                if (entries.remove(key) != null) entries[key] = Entry(now)
            }
        }
        lastNanos = nanos() - start
        return served
    }

    private fun isDue(
        entry: Entry,
        now: Long,
        every: Long,
    ): Boolean {
        val last = entry.last ?: return true
        return now - last >= every
    }
}
