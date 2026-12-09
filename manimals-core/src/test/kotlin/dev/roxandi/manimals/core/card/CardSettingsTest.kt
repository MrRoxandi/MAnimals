package dev.roxandi.manimals.core.card

import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private fun read(
    text: String?,
    diagnostics: MutableList<Diagnostic> = mutableListOf(),
): CardSettings {
    val root = text?.let { YamlLoader.load("config.yml", it).root as? MapNode }
    return cardSettings(root, diagnostics)
}

/** The `card` section of `config.yml` (P2-08). */
class CardSettingsTest {
    @Test
    fun `a server without a card section keeps the card and the nameplate on`() {
        assertEquals(CardSettings(), read(null))
        assertEquals(CardSettings(), read("storage: { flush: 30s }\n"))
    }

    @Test
    fun `the card and its nameplate are switched off one by one`() {
        val off = read("card: { gui: false, tags: false, tag_radius: 8 }\n")

        assertEquals(CardSettings(gui = false, tags = false, tagRadius = 8.0), off)
    }

    @Test
    @Tag("R-CFG-10")
    fun `a wrong value keeps its default and is reported`() {
        val diagnostics = mutableListOf<Diagnostic>()

        val settings = read("card: { gui: maybe, tag_radius: -1 }\n", diagnostics)

        assertEquals(CardSettings(), settings)
        assertEquals(2, diagnostics.size, diagnostics.toString())
    }

    @Test
    fun `a radius of zero is wrong`() {
        val diagnostics = mutableListOf<Diagnostic>()

        read("card: { tag_radius: 0 }\n", diagnostics)

        assertTrue(diagnostics.isNotEmpty())
    }
}
