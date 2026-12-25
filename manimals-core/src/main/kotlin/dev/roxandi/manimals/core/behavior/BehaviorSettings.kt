package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.format
import dev.roxandi.manimals.engine.emotion.MoodSettings
import dev.roxandi.manimals.engine.emotion.moodSettings
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode

private const val PERIOD = 5L
private const val FORCE_PRIORITY = 100
private const val MAX_RADIUS = 64.0
private const val HERD_RADIUS = 16.0
private const val DEFEND_BRAVERY = 0.7
private const val HEARING_RADIUS = 32.0
private const val THREAT_MEMORY = 200L
private const val LOW_HEALTH = 0.25
private const val BLOCK_RADIUS = 8
private const val WANDER_RADIUS = 8.0
private const val FLEE_RADIUS = 16.0
private const val FOLLOW_DISTANCE = 3.0
private const val JUMP_POWER = 0.5
private const val LEAP_POWER = 0.8
private const val CARRIER_SPEED = 0.15

// The tags of vanilla entity types that `#tag` finds next to an animal (Q-111).
private val DEFAULT_VANILLA_TAGS: Map<String, Set<String>> =
    mapOf("wolf" to setOf("predator"), "fox" to setOf("predator"))

// A search of blocks grows with the cube of its radius.
private const val MOST_BLOCK_RADIUS = 16

/** The `behavior`, `personality` and `emotions` sections of `config.yml`. Radii are in blocks. */
public data class BehaviorSettings(
    /** Ticks between routine world scans at full detail. */
    val period: Long = PERIOD,
    /** An interrupt of this priority leaves a state before its `min_time`. */
    val forcePriority: Int = FORCE_PRIORITY,
    /** No search of an expression, event, targeter or goal reaches further. */
    val maxRadius: Double = MAX_RADIUS,
    /** `@herd` without `r`, and the search of `@threat`. */
    val herdRadius: Double = HERD_RADIUS,
    val defendBravery: Double = DEFEND_BRAVERY,
    /** How far thunder is heard. */
    val hearingRadius: Double = HEARING_RADIUS,
    /** How long an animal remembers who hurt it, in ticks. */
    val threatMemory: Long = THREAT_MEMORY,
    /** The share of the maximum health below which `low_health` is raised. */
    val lowHealth: Double = LOW_HEALTH,
    /** `@block` and the `graze` goal look no further; every block inside is looked at. */
    val blockRadius: Int = BLOCK_RADIUS,
    /** `r` of the `wander` goal when it is not written. */
    val wanderRadius: Double = WANDER_RADIUS,
    /** `r` of the `flee` goal when it is not written. */
    val fleeRadius: Double = FLEE_RADIUS,
    /** `distance` of the `follow` goal when it is not written. */
    val followDistance: Double = FOLLOW_DISTANCE,
    /** `power` of `jump` when it is not written. */
    val jumpPower: Double = JUMP_POWER,
    /** `power` of `leap` when it is not written. */
    val leapPower: Double = LEAP_POWER,
    /** How fast a carrier moves at speed 1, in blocks per tick. */
    val carrierSpeed: Double = CARRIER_SPEED,
    /** The `personality` and `emotions` sections of `config.yml`. */
    val mood: MoodSettings = MoodSettings(),
    /** `behavior.vanilla_tags`: the tags of vanilla entity types, by type without `minecraft:`. */
    val vanillaTags: Map<String, Set<String>> = DEFAULT_VANILLA_TAGS,
    val herdEnabled: Boolean = true,
    val emotionsEnabled: Boolean = true,
)

/** A key that is absent or wrong keeps its default; a wrong one is an error. */
@Suppress("CyclomaticComplexMethod")
internal fun behaviorSettings(
    settings: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): BehaviorSettings {
    val herd = settings?.get("herd") as? MapNode
    val section = settings?.get("behavior") as? MapNode
    val mood = moodSettings(settings, diagnostics)
    val defaults =
        BehaviorSettings(
            mood = mood,
            defendBravery =
                herd?.get("defend_bravery")?.let {
                    ValueParser(diagnostics).chance(it)
                } ?: DEFEND_BRAVERY,
            herdRadius = herd?.let { Reader(it, diagnostics).number("radius") } ?: HERD_RADIUS,
        )
    if (section == null) return defaults
    val reader = Reader(section, diagnostics)
    return BehaviorSettings(
        period = reader.duration("period", 1) ?: defaults.period,
        forcePriority = reader.number("force_priority")?.toInt() ?: defaults.forcePriority,
        maxRadius = reader.number("max_radius") ?: defaults.maxRadius,
        herdRadius =
            if (herd?.get("radius") !=
                null
            ) {
                defaults.herdRadius
            } else {
                reader.number("herd_radius") ?: defaults.herdRadius
            },
        defendBravery = defaults.defendBravery,
        hearingRadius = reader.number("hearing_radius") ?: defaults.hearingRadius,
        threatMemory = reader.duration("threat_memory", 0) ?: defaults.threatMemory,
        lowHealth = section["low_health"]?.let { reader.values.chance(it) } ?: defaults.lowHealth,
        blockRadius = reader.number("block_radius")?.toInt()?.coerceAtMost(MOST_BLOCK_RADIUS) ?: defaults.blockRadius,
        wanderRadius = reader.number("wander_radius") ?: defaults.wanderRadius,
        fleeRadius = reader.number("flee_radius") ?: defaults.fleeRadius,
        followDistance = reader.number("follow_distance") ?: defaults.followDistance,
        jumpPower = reader.number("jump_power") ?: defaults.jumpPower,
        leapPower = reader.number("leap_power") ?: defaults.leapPower,
        carrierSpeed = reader.number("carrier_speed") ?: defaults.carrierSpeed,
        mood = mood,
        vanillaTags = section["vanilla_tags"]?.let { vanillaTags(it, diagnostics) } ?: defaults.vanillaTags,
    )
}

/** A map of vanilla entity types to lists of tags; a value of the wrong shape is an error and keeps the defaults. */
private fun vanillaTags(
    node: RawNode,
    diagnostics: MutableList<Diagnostic>,
): Map<String, Set<String>>? {
    val map = node as? MapNode
    if (map == null) {
        val message = "behavior.vanilla_tags is a map of types to lists"
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos)
        return null
    }
    return map.entries.mapValues { (_, entry) ->
        (entry.value as? ListNode)
            ?.items
            .orEmpty()
            .mapNotNull { (it as? ScalarNode)?.value?.removePrefix("#")?.takeIf(String::isNotBlank) }
            .toSet()
    }
}

private class Reader(
    private val section: MapNode,
    private val diagnostics: MutableList<Diagnostic>,
) {
    val values = ValueParser(diagnostics)

    @Suppress("ReturnCount")
    fun duration(
        key: String,
        least: Long,
    ): Long? {
        val node = section[key] ?: return null
        val ticks = values.duration(node)?.ticks ?: return null
        if (ticks < least) wrong(node, "behavior.$key must be at least ${Ticks(least).format()}")
        return ticks.takeIf { it >= least }
    }

    fun number(key: String): Double? {
        val node = section[key] ?: return null
        val number = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
        if (number == null) wrong(node, "behavior.$key is a number from 0")
        return number
    }

    private fun wrong(
        node: RawNode,
        message: String,
    ) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos)
    }
}
