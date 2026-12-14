package dev.roxandi.manimals.engine.emotion

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class MoodSettingsTest {
    private fun read(config: String?): Pair<MoodSettings, List<Diagnostic>> {
        val diagnostics = mutableListOf<Diagnostic>()
        val root = config?.let { YamlLoader.load("config.yml", it).root as? MapNode }
        return moodSettings(root, diagnostics) to diagnostics
    }

    @Test
    @Tag("R-PERS-02")
    @Tag("R-EMO-01")
    @Tag("R-EMO-02")
    @Tag("R-EMO-05")
    fun `without the sections the rule defaults hold`() {
        val (settings, diagnostics) = read(null)
        assertEquals(MoodSettings(), settings)
        assertEquals(0.15, settings.personalitySpread)
        assertEquals(0.2, settings.emotionThreshold)
        assertEquals(600L, settings.halfLife("fear"))
        assertEquals(24_000L, settings.halfLife("longing"))
        assertEquals(0.8, settings.panicThreshold)
        assertEquals(0.3, settings.panicBraveryMax)
        assertEquals(emptyList<Any>(), diagnostics)
    }

    @Test
    fun `the sections set the spread, the threshold, the half-lives and panic`() {
        val (settings, diagnostics) =
            read(
                """
                personality: { spread: 0.05 }
                emotions:
                  threshold: 0.3
                  fear: { half_life: 1m }
                  panic: { threshold: 0.9, bravery_max: 0.4 }
                """,
            )
        assertEquals(0.05, settings.personalitySpread)
        assertEquals(0.3, settings.emotionThreshold)
        assertEquals(1_200L, settings.halfLife("fear"))
        assertEquals(0.9, settings.panicThreshold)
        assertEquals(0.4, settings.panicBraveryMax)
        assertEquals(emptyList<Any>(), diagnostics)
    }

    @Test
    fun `a wrong value keeps the default and is reported`() {
        val cases =
            listOf(
                "personality: { spread: -1 }",
                "emotions: { threshold: 2 }",
                "emotions: { fear: { half_life: 0 } }",
                "emotions: { fear: { half_life: soon } }",
                "emotions: { fear: 5 }",
                "emotions: { panic: { threshold: high } }",
                "emotions: { panic: { bravery_max: 2 } }",
                "personality: { spread: [1] }",
                "personality: { spread: high }",
                "personality: { spread: 1e999 }",
                "emotions: { fear: { half_life: [1] } }",
            )
        cases.forEach { text ->
            val (settings, diagnostics) = read(text)
            assertTrue(diagnostics.any { it.message.isNotBlank() }, text)
            assertEquals(0.15, settings.personalitySpread, text)
            assertEquals(0.2, settings.emotionThreshold, text)
            assertEquals(600L, settings.halfLife("fear"), text)
            assertEquals(0.8, settings.panicThreshold, text)
            assertEquals(0.3, settings.panicBraveryMax, text)
        }
    }
}
