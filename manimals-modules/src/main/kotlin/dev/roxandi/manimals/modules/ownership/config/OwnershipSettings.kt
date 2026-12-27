@file:Suppress("MagicNumber")

package dev.roxandi.manimals.modules.ownership.config

import dev.roxandi.manimals.modules.ownership.domain.OwnershipRules
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode

private const val MINUTE = 1_200L

/** `limits`, `owners_index` and `whistle` of `config.yml`; a wrong key keeps its default and is named in [warn]. */
internal fun ownershipRules(
    root: MapNode?,
    warn: (String) -> Unit,
): OwnershipRules {
    val d = OwnershipRules()

    fun number(
        section: String,
        key: String,
        default: Double,
        max: Double = Int.MAX_VALUE.toDouble(),
    ): Double {
        val node = (root?.get(section) as? MapNode)?.get(key) ?: return default
        val value = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..max }
        if (value == null) warn("MAnimals: $section.$key is a number from 0 to $max; $default is used")
        return value ?: default
    }
    return OwnershipRules(
        defaultLimit = number("limits", "default", d.defaultLimit.toDouble()).toInt(),
        perChunk = number("limits", "per_chunk", d.perChunk.toDouble()).toInt(),
        flushTicks =
            (
                number(
                    "owners_index",
                    "flush",
                    d.flushTicks.toDouble() / MINUTE,
                ) * MINUTE
            ).toLong().coerceAtLeast(1),
        whistleTrust = number("whistle", "trust", d.whistleTrust, 100.0),
        whistleRange = number("whistle", "range", d.whistleRange),
        whistleCooldown = number("whistle", "cooldown_ticks", d.whistleCooldown.toDouble()).toLong(),
        nameLength = number("limits", "name_length", d.nameLength.toDouble(), 64.0).toInt().coerceAtLeast(1),
    )
}
