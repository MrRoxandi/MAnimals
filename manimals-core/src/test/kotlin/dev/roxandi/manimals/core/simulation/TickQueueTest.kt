package dev.roxandi.manimals.core.simulation

import dev.roxandi.manimals.testkit.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private const val MILLI = 1_000_000L

class TickQueueTest {
    private val fixed = { 0L }

    @Test
    @Tag("R-SIM-04")
    fun `no due animal is passed over more than max_skip ticks, whatever the number of animals`() {
        val random = SeededRandom(7)
        repeat(TRIALS) {
            val animals = 1 + random.nextInt(MAX_ANIMALS)
            val budget =
                BudgetSettings(
                    maxAnimals = random.nextInt(MAX_PER_TICK),
                    maxMillis = Double.MAX_VALUE / MILLI / 2,
                    maxSkip = 1L + random.nextInt(MAX_SKIP_BOUND),
                )
            val periods = LongArray(animals) { 1L + random.nextInt(MAX_PERIOD) }
            val queue = TickQueue<Int>(fixed)
            (0 until animals).forEach(queue::add)
            val lastServe = arrayOfNulls<Long>(animals)
            val passes = IntArray(animals)
            for (now in 1L..TICKS) {
                queue.tick(now, budget, { periods[it] }) { key ->
                    lastServe[key] = now
                    passes[key] = 0
                }
                // A due animal that was not served is one more pass; the bound must hold after every tick.
                for (key in 0 until animals) {
                    if (lastServe[key] == now) continue
                    val due = lastServe[key]?.let { now - it >= periods[key] } ?: true
                    if (due) passes[key]++
                    assertTrue(passes[key] <= budget.maxSkip, "animal $key passed $passes times, budget $budget")
                }
            }
        }
    }

    @Test
    @Tag("R-SIM-04")
    fun `the time budget stops the turns of one tick on a fake clock`() {
        var fake = 0L
        val queue = TickQueue<Int>({ fake })
        repeat(TEN) { queue.add(it) }
        val budget = BudgetSettings(maxAnimals = TEN, maxMillis = FIVE_MS, maxSkip = FORTY)
        // Each turn costs 2 ms: 0, 2 and 4 ms are below the 5 ms budget, 6 ms is above it.
        val served = queue.tick(1, budget, { 1L }) { fake += 2 * MILLI }
        assertEquals(3, served)
        assertEquals(6 * MILLI, queue.lastNanos)
    }

    @Test
    @Tag("R-SIM-04")
    fun `the cost that serves report limits the next ticks`() {
        val queue = TickQueue<Int>(fixed)
        repeat(TEN) { queue.add(it) }
        val budget = BudgetSettings(maxAnimals = TEN, maxMillis = FIVE_MS, maxSkip = FORTY)
        // Nothing is known yet: the first tick starts everything, and the turns report 2 ms each.
        assertEquals(TEN, queue.tick(1, budget, { 1L }) { queue.record(2 * MILLI) })
        // 0, 2 and 4 ms are below the 5 ms budget, 6 ms is above it.
        assertEquals(3, queue.tick(2, budget, { 1L }) { queue.record(2 * MILLI) })
        // The turns ran inside the tick, so the fake clock did not move: their cost is not in the report twice.
        assertEquals(0, queue.lastNanos)
    }

    @Test
    @Tag("R-SIM-04")
    fun `the work that a task reports between ticks is added to the next report`() {
        var fake = 0L
        val queue = TickQueue<Int>({ fake })
        queue.add(1)
        val budget = BudgetSettings(maxAnimals = TEN, maxMillis = 1e9, maxSkip = FORTY)
        queue.tick(1, budget, { 1L }) {}
        queue.record(2 * MILLI)
        queue.tick(2, budget, { 1L }) { fake += MILLI }
        // The elapsed millisecond of the tick and the two of the turn that ran outside it.
        assertEquals(3 * MILLI, queue.lastNanos)
    }

    @Test
    @Tag("R-SIM-04")
    fun `a time budget cannot leave a tick without a turn`() {
        val queue = TickQueue<Int>(fixed)
        repeat(TEN) { queue.add(it) }
        val budget = BudgetSettings(maxAnimals = TEN, maxMillis = 0.0, maxSkip = FORTY)
        // The measured time before the first turn may already be over the budget, as a pause of the server is.
        assertEquals(1, queue.tick(1, budget, { 1L }) {})
    }

    @Test
    @Tag("R-SIM-04")
    fun `an overdue animal is served even when the budget has no room`() {
        var fake = 0L
        val queue = TickQueue<Int>({ fake })
        repeat(TEN) { queue.add(it) }
        val budget = BudgetSettings(maxAnimals = 0, maxMillis = 0.0, maxSkip = 2)
        assertEquals(0, queue.tick(1, budget, { 1L }) {})
        assertEquals(0, queue.tick(2, budget, { 1L }) {})
        // Passed over twice: all of them are overdue now.
        assertEquals(TEN, queue.tick(3, budget, { 1L }) {})
    }

    @Test
    @Tag("R-SIM-04")
    fun `served animals go to the back of the queue, so the turns go round`() {
        val queue = TickQueue<Int>(fixed)
        repeat(4) { queue.add(it) }
        val budget = BudgetSettings(maxAnimals = 1, maxMillis = 1e9, maxSkip = 100)
        val order = mutableListOf<Int>()
        for (now in 1L..8L) queue.tick(now, budget, { 1L }) { order += it }
        assertEquals(listOf(0, 1, 2, 3, 0, 1, 2, 3), order)
    }

    @Test
    fun `an animal waits for its period before the next turn`() {
        val queue = TickQueue<Int>(fixed)
        queue.add(1)
        val budget = BudgetSettings(maxAnimals = 10, maxMillis = 1e9, maxSkip = 100)
        assertEquals(1, queue.tick(1, budget, { 5L }) {})
        assertEquals(0, queue.tick(5, budget, { 5L }) {})
        assertEquals(1, queue.tick(6, budget, { 5L }) {})
    }

    @Test
    fun `add keeps one entry per animal and remove and clear forget them`() {
        val queue = TickQueue<Int>(fixed)
        val budget = BudgetSettings(maxAnimals = 10, maxMillis = 1e9, maxSkip = 100)

        // The animals a tick serves are the animals of the queue.
        fun kept(now: Long) = queue.tick(now, budget, { 1L }) {}
        queue.add(1)
        queue.add(1)
        assertEquals(1, kept(10))
        queue.add(2)
        queue.remove(1)
        assertEquals(1, kept(20))
        queue.clear()
        assertEquals(0, kept(30))
    }

    private companion object {
        const val TRIALS = 200
        const val MAX_ANIMALS = 300
        const val MAX_PER_TICK = 8
        const val MAX_SKIP_BOUND = 12
        const val MAX_PERIOD = 25
        const val TICKS = 300L
        const val TEN = 10
        const val FORTY = 40L
        const val FIVE_MS = 5.0
    }
}
