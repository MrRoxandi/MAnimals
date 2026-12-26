package dev.roxandi.manimals.core.simulation

import java.util.concurrent.atomic.AtomicLong

private const val NANOS_PER_MILLI = 1_000_000.0

// How much of the old average of a serve stays when a new one is measured.
private const val KEEP = 0.8

/**
 * The round-robin queue of the animals for the server ticks (R-SIM-04). An animal is due when `every` ticks passed
 * since it was served. A due animal that the budget has no room for is passed over and keeps its place in line. An
 * animal passed over [BudgetSettings.maxSkip] times is served whatever the budget says, so no due animal is passed
 * over more than that many times, whatever the number of animals. Served animals go to the back of the queue.
 * [nanos] is the clock of the budget. A serve runs in the context of its entity, which may be later than its
 * selection; it reports its own cost with [record], and the average cost of a serve limits how many animals one tick
 * may start. A turn that runs inside the tick is already in its time, so it teaches that average without being counted
 * in [lastNanos] twice.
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

    // The work of the serves that ran inside their tasks; tasks may run on any thread.
    private val workNanos = AtomicLong()
    private val workCount = AtomicLong()

    // The running average of what one serve costs, in nanoseconds; 0 until a serve has reported.
    private var perServe = 0.0

    /** Nanoseconds the last [tick] spent on its animals: the choice, the turns it ran, and the work of the earlier
     * turns that a scheduler ran outside it. */
    @Volatile
    public var lastNanos: Long = 0
        private set
    internal var backlog: Int = 0
        private set
    internal var exhausted: Boolean = false
        private set

    /** A serve reports how long its work took, measured inside the task that ran it. */
    public fun record(nanos: Long) {
        workNanos.addAndGet(nanos)
        workCount.incrementAndGet()
    }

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
        // The turns that a scheduler ran outside a tick since the previous one belong to this report.
        val earlier = collect()
        val maxNanos = (budget.maxMillis * NANOS_PER_MILLI).toLong()
        // The overdue animals first, then the rest, each in the order of the queue: one pass, no sort. The animals
        // are listed before any is served, because a serve changes the queue.
        val due = ArrayList<K>()
        val rest = ArrayList<K>()
        for ((key, entry) in entries) {
            if (!isDue(entry, now, every(key))) continue
            if (entry.passed >= budget.maxSkip) due += key else rest += key
        }
        exhausted = due.isNotEmpty()
        due += rest
        backlog = 0
        var served = 0
        for (key in due) {
            val entry = entries[key] ?: continue
            val forced = entry.passed >= budget.maxSkip
            // A stopped clock or a pause before the first serve must not leave the tick without a turn.
            if (!forced && stops(start, served, budget, maxNanos)) {
                entry.passed++
                backlog++
            } else {
                serve(key)
                served++
                if (entries.remove(key) != null) entries[key] = Entry(now)
            }
        }
        lastNanos = nanos() - start + earlier
        exhausted = exhausted || backlog > 0 || served >= budget.maxAnimals
        // What the turns ran inside this tick teaches the average for the next one, without counting in the report.
        collect()
        return served
    }

    // The elapsed time is the truth when the turns run inside the tick; the average price is the truth when a
    // scheduler runs them later. The tick has spent the larger of the two.
    private fun spent(
        start: Long,
        served: Int,
    ): Double = maxOf((nanos() - start).toDouble(), served * perServe)

    private fun stops(
        start: Long,
        served: Int,
        budget: BudgetSettings,
        maxNanos: Long,
    ): Boolean {
        if (served >= budget.maxAnimals) return true
        // Time that passed before the first turn is not the cost of the animals, so it cannot empty the tick.
        return served > 0 && spent(start, served) >= maxNanos
    }

    // Folds the cost of the serves reported since the last call into the average and returns their work. The turns
    // that ran inside [tick] are already in its own time, so they teach the average and are not reported again.
    private fun collect(): Long {
        val work = workNanos.getAndSet(0)
        val count = workCount.getAndSet(0)
        if (count == 0L) return 0L
        val average = work.toDouble() / count
        perServe = if (perServe == 0.0) average else perServe * KEEP + average * (1 - KEEP)
        return work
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
