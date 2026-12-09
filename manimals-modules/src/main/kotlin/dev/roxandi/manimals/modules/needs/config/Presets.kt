package dev.roxandi.manimals.modules.needs.config

import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.manimals.modules.needs.domain.RealityPreset

/** Reads the multipliers of one preset file (R-PRE-01); a key that is absent or wrong keeps its multiplier 1. */
internal object Presets {
    /** The preset of [text], or null when the file is not a map. */
    fun parse(
        id: String,
        text: String,
    ): RealityPreset? {
        val root = YamlLoader.load("presets/$id.yml", text).root as? MapNode ?: return null
        return RealityPreset(
            id = id,
            decay = root.multiplier("decay"),
            damage = root.multiplier("damage"),
            disease = root.multiplier("disease"),
        )
    }

    private fun MapNode.multiplier(key: String): Double {
        val value = (get(key) as? ScalarNode)?.value?.toDoubleOrNull() ?: return 1.0
        return value.takeIf { it.isFinite() && it >= 0 } ?: 1.0
    }
}
