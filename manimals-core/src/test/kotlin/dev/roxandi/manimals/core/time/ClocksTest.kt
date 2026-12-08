package dev.roxandi.manimals.core.time

import dev.roxandi.manimals.engine.time.GameClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ClocksTest {
    @Test
    fun `the game clock moves only by whole ticks`() {
        val clock: GameClock = ServerGameClock()
        assertEquals(0, clock.tick)
        (clock as ServerGameClock).advance()
        assertEquals(1, clock.tick)
        clock.advance(20)
        assertEquals(21, clock.tick)
        assertEquals(0, clock.day)
    }

    @Test
    fun `the game clock does not run backwards`() {
        val clock = ServerGameClock()
        assertThrows<IllegalArgumentException> { clock.advance(-1) }
    }

    @Test
    fun `the system clock is real time`() {
        val clock = SystemClock()
        assertTrue(clock.tick > 0)
    }
}
