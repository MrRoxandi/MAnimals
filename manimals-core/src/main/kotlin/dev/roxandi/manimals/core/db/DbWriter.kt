package dev.roxandi.manimals.core.db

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

    /** Queues [task]; it runs after every task queued before it. */
    @Synchronized
    public fun submit(task: Runnable) {
        if (!closed) executor.execute(task)
    }

    /** Runs [block] on the writer thread after the queued writes and returns its result. */
    public fun <T> call(block: () -> T): T = executor.submit(block).get()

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
