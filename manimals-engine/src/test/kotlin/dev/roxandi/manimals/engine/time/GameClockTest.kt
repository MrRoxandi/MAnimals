package dev.roxandi.manimals.engine.time

import dev.roxandi.manimals.testkit.VirtualClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class GameClockTest {
    @Test
    fun `24000 ticks passed — a new game day starts`() {
        val clock = VirtualClock()
        clock.advanceTicks(23_999)
        assertEquals(0, clock.day)

        clock.advanceTicks(1)

        assertEquals(1, clock.day)
    }
}
