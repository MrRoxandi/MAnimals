package dev.roxandi.manimals.modules.genetics.config

import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.manimals.modules.genetics.domain.GeneticsRules
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private fun root(text: String): MapNode = YamlLoader.load("config.yml", text).root as MapNode

class GeneticsSettingsTest {
    @Test
    fun `the settings of the server are read`() {
        val rules =
            geneticsRules(
                root(
                    """
                    traits: { inherit_mult: 3, max_chance: 0.8 }
                    personality: { inheritance: 0.25, spread: 0.05 }
                    """.trimIndent(),
                ),
                {},
            )

        assertEquals(GeneticsRules(3.0, 0.8, 0.25, 0.05), rules)
    }

    @Test
    fun `a missing config keeps the defaults`() {
        val warnings = mutableListOf<String>()

        assertEquals(GeneticsRules(), geneticsRules(null, { warnings += it }))
        assertEquals(emptyList<String>(), warnings)
    }

    @Test
    fun `a wrong setting keeps its default and is reported`() {
        val warnings = mutableListOf<String>()
        val rules =
            geneticsRules(
                root(
                    """
                    traits: { inherit_mult: -2, max_chance: 4 }
                    personality: { inheritance: -1 }
                    """.trimIndent(),
                ),
                { warnings += it },
            )

        assertEquals(GeneticsRules(), rules)
        assertEquals(3, warnings.size, warnings.toString())
        assertTrue(warnings.all { it.startsWith("MAnimals: ") })
    }
}
