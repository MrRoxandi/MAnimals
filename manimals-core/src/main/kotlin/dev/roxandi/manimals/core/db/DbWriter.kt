package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.core.time.RuntimeTimings
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val CLOSE_TIMEOUT_SECONDS = 30L

/**
 * The one thread that writes to the database (ARCHITECTURE 5): writes are queued in the order they were made and
 * never run on the calling thread. [close] lets every queued write finish before the plugin stops, so nothing is lost.
 * [call] runs a read on the same thread and waits for its result, so a read sees every write made before it.
 */
public class DbWriter(
    threadName: String = "manimals-db",
) : AutoCloseable {
    private val executor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, threadName).apply { isDaemon = true }
        }

    @Volatile
    internal var closed = false
        private set
    internal var timings: RuntimeTimings? = null

    /** Queues [task]; it runs after every task queued before it. */
    @Synchronized
    public fun submit(task: Runnable) {
        if (closed) return
        val metrics = timings
        if (metrics?.enabled != true) return executor.execute(task)
        metrics.queued(task::run) { executor.execute(it) }
    }

    /** Runs [block] on the writer thread after the queued writes and returns its result. */
    public fun <T> call(block: () -> T): T {
        val metrics = timings
        if (metrics?.enabled != true) return executor.submit(block).get()
        return metrics.queued(block) { executor.submit(it) }.get()
    }

    /** Stops taking writes and waits for the queued ones; called when the plugin is disabled. */
    @Synchronized
    public override fun close() {
        if (closed) return
        closed = true
        executor.shutdown()
        if (!executor.awaitTermination(CLOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            executor.shutdownNow()
        }
    }
}
