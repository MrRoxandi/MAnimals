package dev.roxandi.manimals.modules.needs.config

import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.modules.needs.domain.DEFAULT_HYSTERESIS
import dev.roxandi.manimals.modules.needs.domain.NeedFactors
import dev.roxandi.manimals.modules.needs.domain.RealityPreset
import dev.roxandi.manimals.modules.needs.domain.WeightRules

/** The `needs` section of `config.yml`; a key that is absent or wrong keeps its default. */
internal data class NeedsSettings(
    val preset: RealityPreset = RealityPreset(RealityPreset.DEFAULT),
    /** A horizontal speed in blocks per tick from which the animal walks (R-NEED-01). */
    val walkSpeed: Double = DEFAULT_WALK_SPEED,
    val walkFactor: Double = DEFAULT_WALK_FACTOR,
    val runSpeed: Double = DEFAULT_RUN_SPEED,
    val runFactor: Double = DEFAULT_RUN_FACTOR,
    /** Comes from a `SeasonProvider`; 1 while there is none (R-BRG-02). */
    val seasonFactor: Double = 1.0,
    /** A threshold repeats only after the need rose above it by this much (R-NEED-08). */
    val hysteresis: Double = DEFAULT_HYSTERESIS,
    val weight: WeightRules = WeightRules(),
) {
    /** How hard the animal works at [speed] (R-NEED-01): a run, a walk, or resting. */
    fun activity(speed: Double): Double =
        when {
            speed >= runSpeed -> runFactor
            speed >= walkSpeed -> walkFactor
            else -> 1.0
        }

    /** The whole multiplier of one need at [speed]; the preset is applied here and nowhere else (R-PRE-01). */
    fun factors(
        speed: Double,
        /** How much faster the need falls in the season of the world now (R-BRG-02); 1 without a season. */
        season: Double = 1.0,
    ): NeedFactors = NeedFactors(activity = activity(speed), season = seasonFactor * season, preset = preset.decay)

    companion object {
        // 0.02 blocks per tick is the walk speed of `config.yml animation.walk_speed` (Q-100).
        internal const val DEFAULT_WALK_SPEED: Double = 0.02

        internal const val DEFAULT_WALK_FACTOR: Double = 1.5

        // 0.15 blocks per tick is about half the run speed of `config.yml animation.run_speed`.
        internal const val DEFAULT_RUN_SPEED: Double = 0.15

        internal const val DEFAULT_RUN_FACTOR: Double = 3.0
    }
}

/** The `needs` section of `config.yml` and its preset; [warn] receives every key that could not be read. */
internal fun needsSettings(
    root: MapNode?,
    presets: (String) -> String?,
    warn: (String) -> Unit,
): NeedsSettings {
    val section = root?.get("needs") as? MapNode ?: return NeedsSettings()
    val chosen = preset(section, presets, warn)
    val activity = section["activity"] as? MapNode
    val defaults = NeedsSettings()
    return NeedsSettings(
        preset = chosen,
        walkSpeed = activity.number("walk_speed", defaults.walkSpeed, warn),
        walkFactor = activity.number("walk", defaults.walkFactor, warn),
        runSpeed = activity.number("run_speed", defaults.runSpeed, warn),
        runFactor = activity.number("run", defaults.runFactor, warn),
        seasonFactor = section.number("season", defaults.seasonFactor, warn),
        hysteresis = section.number("hysteresis", defaults.hysteresis, warn),
        weight = weightRules(section, chosen, warn),
    )
}

private fun preset(
    section: MapNode,
    presets: (String) -> String?,
    warn: (String) -> Unit,
): RealityPreset {
    val name = (section["preset"] as? ScalarNode)?.value ?: RealityPreset.DEFAULT
    val parsed = presets(name)?.let { Presets.parse(name, it) }
    if (parsed == null) warn("MAnimals: there is no preset $name; the plain multipliers are used")
    return parsed ?: RealityPreset(name)
}

private fun weightRules(
    section: MapNode,
    preset: RealityPreset,
    warn: (String) -> Unit,
): WeightRules {
    val defaults = WeightRules()
    val weight = section["weight"] as? MapNode
    return WeightRules(
        lossPerDay = weight.number("loss", defaults.lossPerDay, warn, "weight"),
        minimum = weight.number("minimum", defaults.minimum, warn, "weight"),
        starveDamagePerHour = section.number("starvation", defaults.starveDamagePerHour, warn),
        thirstDamagePerHour = section.number("thirst", defaults.thirstDamagePerHour, warn),
        // The preset raises the mortality once (R-PRE-01).
        mortality = preset.damage,
    )
}

// A multiplier or a speed is a number that is not negative; [section] names the part of `needs` in the warning.
private fun MapNode?.number(
    key: String,
    default: Double,
    warn: (String) -> Unit,
    section: String? = null,
): Double {
    val node = this?.get(key) ?: return default
    val value = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
    if (value == null) {
        val path = listOfNotNull("needs", section, key).joinToString(".")
        warn("MAnimals: $path is a number from 0; $default is used")
    }
    return value ?: default
}
