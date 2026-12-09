package dev.roxandi.manimals.core.feeding

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.ScalarNode

private const val SATIETY = 20.0
private const val WEIGHT = 0.02
private const val GRASS_QUALITY = 2
private const val ITEM_QUALITY = 3
private const val SEARCH_RADIUS = 8.0

/** The `feeding` section of `config.yml`: what a normal quality food gives and what a mouthful of grass is worth. */
public data class FeedingSettings(
    /** Hunger points a food of quality 3 restores (R-PRD-02). */
    public val satiety: Double = SATIETY,
    /** The weight, as a share of the best weight, a food of quality 3 adds (R-PRD-02). */
    public val weight: Double = WEIGHT,
    /** The quality of a mouthful of grass (R-PRD-02). */
    public val grassQuality: Int = GRASS_QUALITY,
    /** The quality of an item that does not say one, such as plain wheat. */
    public val itemQuality: Int = ITEM_QUALITY,
    /** How far an animal looks for dropped food, in blocks. */
    public val searchRadius: Double = SEARCH_RADIUS,
)

/** Reads `feeding` of `config.yml`; a wrong value keeps its default and is reported. */
public fun feedingSettings(
    settings: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): FeedingSettings {
    val section = settings?.get("feeding") as? MapNode ?: return FeedingSettings()
    val defaults = FeedingSettings()

    fun number(
        key: String,
        default: Double,
    ): Double {
        val raw = section[key] ?: return default
        val value = (raw as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
        return value
            ?: default.also {
                diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "feeding.$key is a number from 0", raw.pos)
            }
    }

    fun quality(
        key: String,
        default: Int,
    ): Int {
        val raw = section[key] ?: return default
        val value = (raw as? ScalarNode)?.value?.toIntOrNull()?.takeIf { it in 1..5 }
        return value
            ?: default.also {
                diagnostics +=
                    Diagnostic(DiagnosticCode.WRONG_VALUE, "feeding.$key is a quality from 1 to 5", raw.pos)
            }
    }

    return FeedingSettings(
        satiety = number("satiety", defaults.satiety),
        weight = number("weight", defaults.weight),
        grassQuality = quality("grass_quality", defaults.grassQuality),
        itemQuality = quality("item_quality", defaults.itemQuality),
        searchRadius = number("search_radius", defaults.searchRadius),
    )
}
