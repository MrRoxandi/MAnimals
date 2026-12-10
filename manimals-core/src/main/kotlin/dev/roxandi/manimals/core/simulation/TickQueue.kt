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
 * selection; it reports its own cost with [record], and the average cost of a serve then limits how many animals one
 * tick may start.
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

    // The work of the serves that ran inside their tasks since the last tick; tasks may run on any thread.
    private val workNanos = AtomicLong()
    private val workCount = AtomicLong()

    // The running average of what one serve costs, in nanoseconds; 0 until a serve has reported.
    private var perServe = 0.0
    private var lastWork = 0L

    /** Nanoseconds the last [tick] spent deciding what to serve, plus the work its earlier serves reported. */
    public var lastNanos: Long = 0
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
        val count = workCount.getAndSet(0)
        val work = workNanos.getAndSet(0)
        if (count > 0) {
            val average = work.toDouble() / count
            perServe = if (perServe == 0.0) average else perServe * KEEP + average * (1 - KEEP)
            lastWork = work
        }
        val maxNanos = (budget.maxMillis * NANOS_PER_MILLI).toLong()
        // The overdue animals first, then the rest, each in the order of the queue: one pass, no sort. The animals
        // are listed before any is served, because a serve changes the queue.
        val due = ArrayList<K>()
        val rest = ArrayList<K>()
        for ((key, entry) in entries) {
            if (!isDue(entry, now, every(key))) continue
            if (entry.passed >= budget.maxSkip) due += key else rest += key
        }
        due += rest
        var served = 0
        for (key in due) {
            val entry = entries[key] ?: continue
            val overdue = entry.passed >= budget.maxSkip
            if (!overdue && (served >= budget.maxAnimals || nanos() - start + served * perServe >= maxNanos)) {
                entry.passed++
            } else {
                serve(key)
                served++
                if (entries.remove(key) != null) entries[key] = Entry(now)
            }
        }
        lastNanos = nanos() - start + lastWork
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
