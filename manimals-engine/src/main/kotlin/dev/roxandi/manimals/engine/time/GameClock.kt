package dev.roxandi.manimals.engine.time

internal const val TICKS_PER_GAME_DAY = 24_000L

/** Game time in server ticks. The only source of time for game logic (R-TIME-01). */
@JvmDefaultWithoutCompatibility
interface GameClock {
    val tick: Long

    /** Whole game days (`gd`) passed. */
    val day: Long get() = tick / TICKS_PER_GAME_DAY
}
