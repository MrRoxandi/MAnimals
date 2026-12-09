package dev.roxandi.manimals.core.feeding

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class FeedingSettingsTest {
    private fun read(config: String?): Pair<FeedingSettings, List<Diagnostic>> {
        val diagnostics = mutableListOf<Diagnostic>()
        val root = config?.let { YamlLoader.load("config.yml", it).root as? MapNode }
        return feedingSettings(root, diagnostics) to diagnostics
    }

    @Test
    @Tag("R-PRD-02")
    fun `without the section a normal food gives twenty and grass is quality two`() {
        val (settings, diagnostics) = read(null)
        assertEquals(FeedingSettings(), settings)
        assertEquals(20.0, settings.satiety)
        assertEquals(0.02, settings.weight)
        assertEquals(2, settings.grassQuality)
        assertEquals(3, settings.itemQuality)
        assertEquals(emptyList<Any>(), diagnostics)
    }

    @Test
    @Tag("R-PRD-02")
    fun `the section sets the amounts and the qualities`() {
        val (settings, diagnostics) =
            read(
                """
                feeding:
                  satiety: 30
                  weight: 0.05
                  grass_quality: 1
                  item_quality: 5
                  search_radius: 4
                """,
            )
        assertEquals(FeedingSettings(30.0, 0.05, 1, 5, 4.0), settings)
        assertEquals(emptyList<Any>(), diagnostics)
    }

    @Test
    @Tag("R-PRD-02")
    fun `a wrong value keeps the default and is reported`() {
        val (settings, diagnostics) =
            read(
                """
                feeding:
                  satiety: much
                  weight: -1
                  grass_quality: 9
                  item_quality: plain
                  search_radius: far
                """,
            )
        assertEquals(FeedingSettings(), settings)
        assertEquals(5, diagnostics.size)
        assertTrue(diagnostics.all { it.message.startsWith("feeding.") }, diagnostics.toString())
    }
}
