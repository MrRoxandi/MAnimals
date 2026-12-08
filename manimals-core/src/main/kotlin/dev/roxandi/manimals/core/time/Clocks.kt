package dev.roxandi.manimals.core.time

import dev.roxandi.manimals.engine.config.TimeUnit
import dev.roxandi.manimals.engine.time.GameClock

/**
 * The clock of real time, in ticks of 20 per second. It is used where the game time does not matter, such as a
 * benchmark; animal ages and needs run on [ServerGameClock].
 */
public class SystemClock : GameClock {
    private val ticksPerSecond: Long = TimeUnit.SECOND.ticks

    public override val tick: Long
        get() = System.currentTimeMillis() * ticksPerSecond / MILLIS_PER_SECOND

    private companion object {
        private const val MILLIS_PER_SECOND: Long = 1_000
    }
}

/**
 * The game clock of the server: it counts the ticks the server has actually run, so an animal does not age while the
 * server is off. The tick loop calls [advance] once per server tick.
 */
public class ServerGameClock : GameClock {
    @Volatile
    private var current: Long = 0

    public override val tick: Long get() = current

    /** Moves the clock forward by [ticks] server ticks. */
    public fun advance(ticks: Long = 1) {
        require(ticks >= 0) { "a clock does not run backwards" }
        current += ticks
    }
}
