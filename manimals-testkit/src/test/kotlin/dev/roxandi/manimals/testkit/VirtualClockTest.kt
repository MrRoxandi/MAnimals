package dev.roxandi.manimals.testkit

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class VirtualClockTest {
    @Test
    fun `time is advanced — ticks follow at 20 per second`() {
        val clock = VirtualClock(startTick = 7)
        assertEquals(7, clock.tick)

        clock.advance(5.seconds)
        clock.advanceTicks(3)

        assertEquals(110, clock.tick)
        clock.advance(20.minutes)
        assertEquals(1, clock.day)
    }

    @Test
    fun `step backwards or between ticks — rejected and the clock stays`() {
        val clock = VirtualClock()

        assertThrows(IllegalArgumentException::class.java) { clock.advanceTicks(-1) }
        assertThrows(IllegalArgumentException::class.java) { clock.advance((-1).seconds) }
        assertThrows(IllegalArgumentException::class.java) { clock.advance(75.milliseconds) }
        assertEquals(0, clock.tick)
    }
}
