@file:Suppress("MagicNumber")

package dev.roxandi.manimals.modules.taming.config

import dev.roxandi.manimals.modules.taming.domain.DAY
import dev.roxandi.manimals.modules.taming.domain.TamingRules
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode

private const val HOUR = 1_000L
private const val SECOND = 20L

/** The `taming` section of `config.yml`; a key that is absent or wrong keeps its default and is named in [warn]. */
internal fun tamingRules(
    root: MapNode?,
    warn: (String) -> Unit,
): TamingRules {
    val d = TamingRules()
    val taming = root?.get("taming") as? MapNode
    val feeding = taming?.get("feeding") as? MapNode
    val breaking = taming?.get("breaking") as? MapNode
    val trust = taming?.get("trust") as? MapNode

    fun MapNode?.number(
        path: String,
        key: String,
        default: Double,
        max: Double = Double.MAX_VALUE,
    ): Double {
        val node = this?.get(key) ?: return default
        val value = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..max }
        if (value == null) warn("MAnimals: $path.$key is a number from 0 to $max; $default is used")
        return value ?: default
    }
    return TamingRules(
        feedingBase = feeding.number("taming.feeding", "base", d.feedingBase, 1.0),
        feedingMax = feeding.number("taming.feeding", "max", d.feedingMax, 1.0),
        breakingDifficulty = breaking.number("taming.breaking", "difficulty", d.breakingDifficulty),
        breakingWindow =
            (breaking.number("taming.breaking", "window", d.breakingWindow.toDouble() / SECOND) * SECOND).toLong(),
        startTrust = trust.number("taming.trust", "start", d.startTrust, 100.0),
        treatGain = trust.number("taming.trust", "treat_gain", d.treatGain, 100.0),
        treatCooldown =
            (
                trust.number(
                    "taming.trust",
                    "treat_cooldown",
                    d.treatCooldown.toDouble() / HOUR,
                ) * HOUR
            ).toLong(),
        hitPenalty = trust.number("taming.trust", "hit_penalty", d.hitPenalty, 100.0),
        absenceGrace = (trust.number("taming.trust", "absence_grace", d.absenceGrace.toDouble() / DAY) * DAY).toLong(),
        absenceDecay = trust.number("taming.trust", "absence_decay", d.absenceDecay, 100.0),
        hungerBelow = trust.number("taming.trust", "hunger_below", d.hungerBelow, 100.0),
        hungerDecay = trust.number("taming.trust", "hunger_decay", d.hungerDecay, 100.0),
        fleeThreshold = trust.number("taming.trust", "flee_threshold", d.fleeThreshold, 100.0),
        fleeChance = trust.number("taming.trust", "flee_chance", d.fleeChance, 1.0),
    )
}
