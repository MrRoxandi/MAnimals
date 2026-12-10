package dev.roxandi.manimals.modules.genetics.config

import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.emotion.moodSettings
import dev.roxandi.manimals.modules.genetics.domain.GeneticsRules

/**
 * The `traits` and `personality` sections of `config.yml` as the rules of R-GEN-04 and R-PERS-02; a key that is
 * absent or wrong keeps its default and is named in [warn]. `personality.spread` is read as the core reads it, and the
 * core reports it, so a wild roll and a newborn share one spread.
 */
internal fun geneticsRules(
    root: MapNode?,
    warn: (String) -> Unit,
): GeneticsRules {
    val defaults = GeneticsRules()
    val traits = root?.get("traits") as? MapNode
    val personality = root?.get("personality") as? MapNode
    return GeneticsRules(
        inheritMult = traits.number("inherit_mult", defaults.inheritMult, warn, "traits"),
        maxChance = traits.chance("max_chance", defaults.maxChance, warn),
        personalityInheritance = personality.chance("inheritance", defaults.personalityInheritance, warn),
        personalitySpread = moodSettings(root, mutableListOf()).personalitySpread,
    )
}

// A multiplier is a number that is not negative.
private fun MapNode?.number(
    key: String,
    default: Double,
    warn: (String) -> Unit,
    section: String,
): Double {
    val node = this?.get(key) ?: return default
    val value = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
    if (value == null) warn("MAnimals: $section.$key is a number from 0; $default is used")
    return value ?: default
}

// A share is a number from 0 to 1.
private fun MapNode?.chance(
    key: String,
    default: Double,
    warn: (String) -> Unit,
): Double {
    val node = this?.get(key) ?: return default
    val value = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it in 0.0..1.0 }
    if (value == null) warn("MAnimals: personality.$key is a share from 0 to 1; $default is used")
    return value ?: default
}
