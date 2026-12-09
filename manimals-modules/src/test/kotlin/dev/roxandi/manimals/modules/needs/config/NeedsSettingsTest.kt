package dev.roxandi.manimals.modules.needs.config

import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.manimals.modules.needs.domain.RealityPreset
import dev.roxandi.manimals.modules.needs.domain.WeightRules
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class NeedsSettingsTest {
    private val warnings = mutableListOf<String>()

    private fun read(text: String?): NeedsSettings {
        val root = text?.let { YamlLoader.load("config.yml", it).root as? MapNode }
        val presets = { id: String ->
            when (id) {
                "medium" -> {
                    """
                    decay: 1.0
                    damage: 1.0
                    disease: 1.0
                    """.trimIndent()
                }

                "custom" -> {
                    """
                    decay: 2.0
                    damage: 3.0
                    disease: 4.0
                    """.trimIndent()
                }

                else -> {
                    null
                }
            }
        }
        return needsSettings(root, presets, warnings::add)
    }

    @Test
    @Tag("R-NEED-01")
    fun `without a section the defaults of the module are used`() {
        val settings = read(null)
        assertEquals(NeedsSettings(), settings)
        assertEquals(RealityPreset.DEFAULT, settings.preset.id)
        assertEquals(0, warnings.size)
        assertEquals(WeightRules(), settings.weight)
    }

    @Test
    @Tag("R-NEED-01")
    fun `the activity table turns a speed into a multiplier`() {
        val settings = read("needs: { activity: { walk_speed: 0.1, walk: 2.0, run_speed: 0.5, run: 4.0 } }")
        assertEquals(1.0, settings.activity(0.0))
        assertEquals(2.0, settings.activity(0.1))
        assertEquals(2.0, settings.activity(0.49))
        assertEquals(4.0, settings.activity(0.5))
        assertEquals(4.0, settings.activity(3.0))
    }

    @Test
    @Tag("R-PRE-01")
    fun `the preset multiplier enters the factors exactly once`() {
        val settings = read("needs: { preset: custom, activity: { walk_speed: 0.0, walk: 2.0 } }")
        assertEquals(3.0, settings.preset.damage)
        assertEquals(2.0 * 2.0, settings.factors(speed = 0.05).total)
        assertEquals(3.0, settings.weight.mortality)
    }

    @Test
    @Tag("R-NEED-03")
    fun `the weight and the damage are read`() {
        val settings = read("needs: { weight: { loss: 0.4, minimum: 0.7 }, starvation: 2.0, thirst: 3.0 }")
        assertEquals(0.4, settings.weight.lossPerDay)
        assertEquals(0.7, settings.weight.minimum)
        assertEquals(2.0, settings.weight.starveDamagePerHour)
        assertEquals(3.0, settings.weight.thirstDamagePerHour)
        assertEquals(1.0, settings.weight.mortality)
    }

    @Test
    @Tag("R-NEED-01")
    fun `a wrong number is reported and the default stays`() {
        val settings = read("needs: { activity: { walk: soon, run: -1 }, hysteresis: high, season: -2 }")
        assertEquals(NeedsSettings().walkFactor, settings.walkFactor)
        assertEquals(NeedsSettings().runFactor, settings.runFactor)
        assertEquals(NeedsSettings().hysteresis, settings.hysteresis)
        assertEquals(1.0, settings.seasonFactor)
        assertEquals(4, warnings.size)
    }

    @Test
    @Tag("R-PRE-01")
    fun `an unknown preset falls back to the medium multipliers`() {
        val settings = read("needs: { preset: lost }")
        assertEquals("lost", settings.preset.id)
        assertEquals(1.0, settings.preset.decay)
        assertEquals(listOf("MAnimals: there is no preset lost; the plain multipliers are used"), warnings)
    }
}
