package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.Seasons
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModulesTest {
    private val animal =
        object : Animal {
            override val id = java.util.UUID.randomUUID()
            override val species = NamespacedId.of("horse")
        }

    @Test
    fun `an animal without a needs module reads as fed and at full weight`() {
        assertTrue(animal.needs.isEmpty())
        assertEquals(1.0, animal.weight)
    }

    @Test
    fun `a need has the thresholds of R-NEED-08 by default`() {
        val spec = NeedSpec()
        assertNull(spec.decay)
        assertEquals(30.0, spec.low)
        assertEquals(10.0, spec.critical)
        assertEquals(30.0, NeedSpec.DEFAULT_LOW)
        assertEquals(10.0, NeedSpec.DEFAULT_CRITICAL)
        // R-BRG-02: without a `SeasonProvider` a need has no multipliers of a season.
        assertTrue(spec.seasons.isEmpty())
    }

    @Test
    fun `a simulation turn defaults to one tick at rest at full detail`() {
        val turn = SimulationTurn(animal, Lod.FULL, elapsed = 1)
        assertEquals(animal, turn.animal)
        assertEquals(Lod.FULL, turn.lod)
        assertEquals(1, turn.elapsed)
        assertEquals(false, turn.catchUp)
        assertEquals(0.0, turn.speed)
        assertNull(turn.season)
        assertEquals(turn, turn.copy(catchUp = true).copy(catchUp = false))
    }

    @Test
    fun `the four seasons are the words of a provider and of a species file`() {
        assertEquals(listOf("spring", "summer", "autumn", "winter"), Seasons.ALL)
        assertEquals(Seasons.ALL.size, Seasons.ALL.toSet().size)
    }

    @Test
    fun `a registry entry has the zero priority and the entries of a module are ids`() {
        val axis =
            object : PersonalityAxis {
                override val id = NamespacedId.of("truffles", "greed")
            }
        assertEquals(0, axis.priority)
        assertEquals("greed", axis.id.path)
    }
}
