package dev.roxandi.manimals.testkit

import dev.roxandi.manimals.engine.random.RandomSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-TIME-03")
class SeededRandomTest {
    private fun RandomSource.draws() = List(5) { nextDouble() } + List(5) { nextInt(1000).toDouble() }

    @Test
    fun `same seed — same sequence, another seed — another one`() {
        assertEquals(SeededRandom(42).draws(), SeededRandom(42).draws())
        assertNotEquals(SeededRandom(42).draws(), SeededRandom(43).draws())
    }

    @Test
    fun `event stream — depends on seed and event, not on earlier draws`() {
        val used = SeededRandom(42).apply { draws() }

        assertEquals(SeededRandom(42).stream(3).draws(), used.stream(3).draws())
        assertNotEquals(used.stream(3).draws(), used.stream(4).draws())
        assertNotEquals(used.stream(3).draws(), SeededRandom(43).stream(3).draws())
        assertNotEquals(SeededRandom(42).draws(), SeededRandom(42).stream(0).draws())
    }

    // A changed algorithm would silently change outcomes already recorded in other golden files.
    @Test
    fun `sequence — pinned`() {
        val values = SeededRandom(42).draws() + SeededRandom(42).stream(1).draws()

        GoldenFile.assertMatches("seeded-random.txt", values.joinToString("\n", postfix = "\n"))
    }
}
