package dev.roxandi.manimals.core.simulation

import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class SimulationSettingsTest {
    private fun read(config: String?): Pair<SimulationSettings, List<Diagnostic>> {
        val diagnostics = mutableListOf<Diagnostic>()
        val root = config?.let { YamlLoader.load("config.yml", it).root as? MapNode }
        return simulationSettings(root, diagnostics) to diagnostics
    }

    @Test
    @Tag("R-SIM-01")
    @Tag("R-SIM-04")
    @Tag("R-SIM-05")
    fun `without the section the rule defaults hold`() {
        val (settings, diagnostics) = read(null)
        assertEquals(SimulationSettings(), settings)
        assertEquals(32.0, settings.lod.fullRadius)
        assertEquals(96.0, settings.lod.simpleRadius)
        assertEquals(64, settings.budget.maxAnimals)
        assertEquals(40L, settings.budget.maxSkip)
        assertEquals(3 * 24_000L, settings.catchUpMax)
        assertEquals(emptyList<Any>(), diagnostics)
    }

    @Test
    fun `the sections set the levels, the budget and the catch-up`() {
        val (settings, diagnostics) =
            read(
                """
                simulation:
                  lod: { full_radius: 10, simple_radius: 50, simple_every: 7t, sleeping_every: 1m, sleeping_check: 3t, full_check: 4t }
                  budget: { max_animals: 8, max_ms: 2.5, max_skip: 5 }
                  catchup: { max: 2gd }
                """,
            )
        assertEquals(LodSettings(10.0, 50.0, 7L, 1_200L, 3L, 4L), settings.lod)
        assertEquals(BudgetSettings(8, 2.5, 5L), settings.budget)
        assertEquals(2 * 24_000L, settings.catchUpMax)
        assertEquals(emptyList<Any>(), diagnostics)
    }

    @Test
    fun `a wrong value keeps the default and is reported`() {
        val (settings, diagnostics) =
            read(
                """
                simulation:
                  lod: { full_radius: near }
                  budget: { max_ms: -1 }
                """,
            )
        assertEquals(32.0, settings.lod.fullRadius)
        assertEquals(4.0, settings.budget.maxMillis)
        assertEquals(2, diagnostics.size)
        assertTrue(diagnostics.first().message.contains("simulation.lod.full_radius"))
    }

    @Test
    @Tag("R-SIM-01")
    @Tag("R-SIM-02")
    @Tag("R-SIM-03")
    fun `the distance to the nearest player picks the level`() {
        val lod = LodSettings()
        assertEquals(Lod.FULL, lod.level(0.0))
        assertEquals(Lod.FULL, lod.level(32.0))
        assertEquals(Lod.SIMPLE, lod.level(32.5))
        assertEquals(Lod.SIMPLE, lod.level(96.0))
        assertEquals(Lod.SLEEPING, lod.level(96.5))
        assertEquals(Lod.SLEEPING, lod.level(Double.POSITIVE_INFINITY))
    }

    @Test
    @Tag("R-SIM-02")
    @Tag("R-SIM-03")
    fun `each level has its own period in server ticks`() {
        val lod = LodSettings()
        assertEquals(1L, lod.every(Lod.FULL))
        assertEquals(20L, lod.every(Lod.SIMPLE))
        assertEquals(20L, lod.every(Lod.SLEEPING))
    }
}
