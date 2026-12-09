package dev.roxandi.manimals.modules.needs.config

import dev.roxandi.manimals.modules.needs.domain.RealityPreset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class PresetsTest {
    @Test
    @Tag("R-PRE-01")
    fun `a preset reads only its multipliers`() {
        val light =
            Presets.parse(
                "light",
                """
                decay: 0.5
                damage: 0.5
                disease: 0.5
                """.trimIndent(),
            )
        assertEquals(RealityPreset("light", 0.5, 0.5, 0.5), light)
    }

    @Test
    @Tag("R-PRE-01")
    fun `a missing or wrong multiplier stays 1`() {
        val preset = Presets.parse("custom", "decay: soon\ndamage: -1\n")
        assertEquals(RealityPreset("custom", 1.0, 1.0, 1.0), preset)
    }

    @Test
    @Tag("R-PRE-01")
    fun `a file that is not a map is not a preset`() {
        assertNull(Presets.parse("broken", "- decay\n"))
    }

    @Test
    @Tag("R-PRE-01")
    fun `the presets in the jar are the three of R-PRE-01`() {
        val read = { name: String ->
            checkNotNull(PresetsTest::class.java.getResourceAsStream("/presets/$name.yml")) {
                "no preset $name in the jar"
            }.bufferedReader().use { it.readText() }
        }
        val light = checkNotNull(Presets.parse("light", read("light")))
        val medium = checkNotNull(Presets.parse("medium", read("medium")))
        val hardcore = checkNotNull(Presets.parse("hardcore", read("hardcore")))
        assertEquals(0.5, light.decay)
        assertEquals(1.0, medium.decay)
        assertEquals(2.0, hardcore.decay)
        // Only the multipliers differ: the values are ordered light < medium < hardcore.
        listOf(light, medium, hardcore).zipWithNext().forEach { (gentle, harsh) ->
            assertEquals(true, gentle.decay < harsh.decay)
            assertEquals(true, gentle.damage < harsh.damage)
            assertEquals(true, gentle.disease < harsh.disease)
        }
    }
}
