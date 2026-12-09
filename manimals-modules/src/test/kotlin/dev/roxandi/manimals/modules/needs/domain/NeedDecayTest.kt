package dev.roxandi.manimals.modules.needs.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class NeedDecayTest {
    @Test
    @Tag("R-NEED-01")
    fun `the decay table multiplies the speed of the need by every factor`() {
        val factors = NeedFactors(activity = 2.0, season = 0.5, preset = 1.5)
        assertEquals(1.5, factors.total, 1e-12)
        // 100 - 0.01 * 1.5 * 200 = 97
        assertEquals(97.0, NeedDecay.step(100.0, 0.01, 200, factors), 1e-9)
        assertEquals(50.0, NeedDecay.step(50.0, 0.01, 0, factors), 1e-12)
    }

    @Test
    @Tag("R-NEED-01")
    fun `a need stays inside 0 and 100`() {
        assertEquals(0.0, NeedDecay.step(1.0, 1.0, 10))
        assertEquals(100.0, NeedDecay.step(100.0, 0.0, 10))
    }

    @Test
    @Tag("R-SIM-06")
    fun `a catch-up over n ticks equals n single ticks`() {
        val factors = NeedFactors(activity = 1.7, season = 1.2, preset = 2.0)
        val once = NeedDecay.step(87.5, 0.0003, 1_000, factors)
        val many = (1..1_000).fold(87.5) { value, _ -> NeedDecay.step(value, 0.0003, 1, factors) }
        assertEquals(many, once, 1e-9)
    }

    @Test
    @Tag("R-NEED-01")
    fun `a need falls no faster than the content says without factors`() {
        assertTrue(NeedDecay.step(100.0, 0.001, 1) < 100.0)
        assertEquals(NeedDecay.step(100.0, 0.001, 1), NeedDecay.step(100.0, 0.001, 1, NeedFactors()))
    }
}
