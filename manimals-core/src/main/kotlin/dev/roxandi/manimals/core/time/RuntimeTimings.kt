package dev.roxandi.manimals.core.time

import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

/** Inclusive timings. Decisions and database tasks can overlap a tick or finish after it. */
public enum class Phase {
    TICK,
    SIMULATION,
    PERCEPTION,
    DECISION,
    APPLY,
    MOVEMENT,
    ANIMATION,
    MODEL,
    PROVIDER,
    DEBUG,
    SAVE,
    POPULATION,
    DB_WAIT,
    DB_WORK,
}

/** Opt-in counters per runtime. Readers sample deltas; no histories or entity references are retained here. */
public class RuntimeTimings internal constructor(
    internal val clock: NanoClock = SystemNanoClock(),
) {
    @Volatile
    public var enabled: Boolean = false
    private val elapsed = AtomicLongArray(Phase.entries.size)
    private val counts = AtomicLongArray(Phase.entries.size)
    private val queuedTasks = AtomicLong()

    public fun nanos(phase: Phase): Long = elapsed.get(phase.ordinal)

    public fun calls(phase: Phase): Long = counts.get(phase.ordinal)

    public val waiting: Long get() = queuedTasks.get()

    internal fun record(
        phase: Phase,
        start: Long,
    ) {
        elapsed.addAndGet(phase.ordinal, clock.nanos() - start)
        counts.incrementAndGet(phase.ordinal)
    }

    internal inline fun <T, R> queued(
        crossinline task: () -> T,
        submit: (() -> T) -> R,
    ): R {
        val start = clock.nanos()
        queuedTasks.incrementAndGet()
        try {
            return submit {
                queuedTasks.decrementAndGet()
                record(Phase.DB_WAIT, start)
                measure(Phase.DB_WORK) { task() }
            }
        } catch (rejected: RejectedExecutionException) {
            queuedTasks.decrementAndGet()
            throw rejected
        }
    }
}

internal inline fun <T> RuntimeTimings?.measure(
    phase: Phase,
    task: () -> T,
): T {
    if (this == null || !enabled) return task()
    val start = clock.nanos()
    try {
        return task()
    } finally {
        record(phase, start)
    }
}
