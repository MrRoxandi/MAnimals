package dev.roxandi.manimals.modules.products.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** R-PRD-03: timer products come by `every`, action products wait for their cooldown. */
@Tag("R-PRD-03")
class TimersTest {
    @Test
    fun `a timer gives one product per period and keeps the rest`() {
        val timer = ProductTimer(everyTicks = 100)

        assertEquals(0, timer.step(60))
        assertEquals(1, timer.step(60))
        assertEquals(0, timer.step(39))
        assertEquals(1, timer.step(41))
    }

    @Test
    fun `a catch-up over many periods gives every product the ticks would have given`() {
        val timer = ProductTimer(everyTicks = 100)

        assertEquals(3, timer.step(350))
        assertEquals(0, timer.step(49))
        assertEquals(1, timer.step(1))
    }

    @Test
    fun `a timer needs a positive period`() {
        assertThrows(IllegalArgumentException::class.java) { ProductTimer(everyTicks = 0) }
    }

    @Test
    fun `a cooldown lets an action through once and then waits`() {
        val cooldown = Cooldown(ticks = 100)

        assertTrue(cooldown.take())
        cooldown.tick(99)
        assertFalse(cooldown.take())
        cooldown.tick(1)
        assertTrue(cooldown.take())
    }

    @Test
    fun `a cooldown of zero ticks never waits`() {
        val cooldown = Cooldown(ticks = 0)

        assertTrue(cooldown.take())
        assertTrue(cooldown.take())
    }

    @Test
    fun `a cooldown never goes below zero and a negative one is refused`() {
        val cooldown = Cooldown(ticks = 10)

        assertTrue(cooldown.take())
        cooldown.tick(1_000)
        assertTrue(cooldown.take())
        assertThrows(IllegalArgumentException::class.java) { Cooldown(ticks = -1) }
    }

    @Test
    fun `an average is weighted by the ticks of each value`() {
        val average = Average()

        assertNull(average.mean())
        average.add(value = 100.0, ticks = 30)
        average.add(value = 40.0, ticks = 10)
        assertEquals(85.0, average.mean())
        average.add(value = 5.0, ticks = 0)
        assertEquals(85.0, average.mean())
        average.reset()
        assertNull(average.mean())
    }
}
