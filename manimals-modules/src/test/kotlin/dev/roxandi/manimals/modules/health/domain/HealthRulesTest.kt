package dev.roxandi.manimals.modules.health.domain

import dev.roxandi.manimals.engine.random.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class HealthRulesTest {
    @Test
    @Tag("R-LIFE-05")
    fun `death ages fill the configured window over ten thousand rolls`() {
        val ages = (1L..10_000L).map { oldAgeAt(1000, 100, SeededRandom(it)) }
        assertTrue(ages.all { it in 1001..1100 })
        assertTrue(ages.distinct().size > 90)
        assertTrue(ages.average() in 1049.0..1052.0)
    }

    @Test
    @Tag("R-HLTH-01")
    fun `daily disease risk multiplies independently configured risk factors and immunity`() {
        assertEquals(0.06, diseaseRisk(0.01, 2.0, 3.0, 2.0, 1.0, 0.5), 1e-10)
        assertEquals(1.0, diseaseRisk(0.5, 2.0, 2.0, 2.0, 2.0, 0.0))
        assertEquals(0.0, diseaseRisk(0.5, 2.0, 2.0, 2.0, 2.0, 1.0))
        assertEquals(0.375, immunity(0.5, 0.25, 1.0))
    }

    @Test
    @Tag("R-HLTH-02")
    fun `transmission uses a spherical radius and the target immunity`() {
        assertEquals(0.125, contagiousChance(25.0, 5.0, 0.25, 0.5))
        assertEquals(0.0, contagiousChance(25.01, 5.0, 0.25, 0.5))
        assertEquals(0.0, contagiousChance(0.0, 5.0, 0.25, 1.0))
    }

    @Test
    @Tag("R-HLTH-03")
    fun `veterinarian multiplies cure chance which is capped at one`() {
        assertEquals(0.4, cureChance(0.4, false, 3.0))
        assertEquals(1.0, cureChance(0.4, true, 3.0))
        assertEquals(0.8, cureChance(0.4, true, 2.0))
    }
}
