package dev.roxandi.manimals.core.time

import dev.roxandi.manimals.engine.time.GameClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText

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
    fun `a time scale multiplies a server tick and keeps the fraction`() {
        val clock = ServerGameClock()
        clock.timeScale(2.0)
        clock.advance()
        assertEquals(2, clock.tick)
        assertEquals(2.0, clock.timeScale)

        clock.timeScale(1.5)
        clock.advance()
        assertEquals(3, clock.tick)
        clock.advance()
        assertEquals(5, clock.tick)

        clock.timeScale(0.0)
        repeat(5) { clock.advance() }
        assertEquals(5, clock.tick)
        // The unscaled form still restores a saved time.
        clock.advance(10)
        assertEquals(15, clock.tick)

        assertThrows<IllegalArgumentException> { clock.timeScale(-1.0) }
        assertThrows<IllegalArgumentException> { clock.timeScale(Double.NaN) }
    }

    @Test
    fun `the system clock is real time`() {
        val clock = SystemClock()
        assertTrue(clock.tick > 0)
    }

    @Test
    fun `the clock file keeps the time and never overwrites what it cannot read`(
        @TempDir root: Path,
    ) {
        val logs = mutableListOf<String>()
        val path = root.resolve("data/game-time")
        val file = ClockFile(path) { logs += it }
        assertEquals(0, file.load())
        file.save(42)
        assertEquals(42, ClockFile(path) { logs += it }.load())
        assertTrue(logs.isEmpty(), logs.toString())

        listOf("soon", "-1").forEach { text ->
            path.writeText(text)
            val broken = ClockFile(path) { logs += it }
            assertEquals(0, broken.load())
            broken.save(7)
            assertEquals(text, path.readText())
        }
    }

    @Test
    fun `a clock file that cannot be read or written is reported`(
        @TempDir root: Path,
    ) {
        val logs = mutableListOf<String>()
        // A directory in the place of the file.
        val unreadable = ClockFile(root) { logs += it }
        assertEquals(0, unreadable.load())
        val taken = root.resolve("taken").also { it.writeText("x") }
        ClockFile(taken.resolve("game-time")) { logs += it }.save(1)
        assertTrue(logs.any { "cannot read" in it } && logs.any { "cannot save" in it }, logs.toString())
    }
}
