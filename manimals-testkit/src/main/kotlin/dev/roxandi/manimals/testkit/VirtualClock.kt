package dev.roxandi.manimals.testkit

import dev.roxandi.manimals.engine.time.GameClock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private val TICK = 50.milliseconds

/** A clock that moves only when a test tells it to. */
class VirtualClock(
    startTick: Long = 0,
) : GameClock {
    override var tick: Long = startTick
        private set

    fun advanceTicks(ticks: Long) {
        require(ticks >= 0) { "time cannot go back: $ticks ticks" }
        tick += ticks
    }

    /** Advances by real time at 20 ticks per second; [duration] must be a whole number of ticks. */
    fun advance(duration: Duration) {
        val ticks = (duration / TICK).toLong()
        require(TICK * ticks.toDouble() == duration) { "$duration is not a whole number of ticks" }
        advanceTicks(ticks)
    }
}
