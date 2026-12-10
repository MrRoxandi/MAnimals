package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.emotion.MoodSettings

// The keys of `emotions` that are settings, not emotions of their own.
private val SETTINGS = setOf("threshold", "panic")

/** The `personality` and `emotions` sections of `config.yml`; a key that is absent or wrong keeps its default. */
internal fun moodSettings(
    root: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): MoodSettings {
    val defaults = MoodSettings()
    val reader = ValueParser(diagnostics)
    val personality = root?.get("personality") as? MapNode
    val emotions = root?.get("emotions") as? MapNode
    val panic = emotions?.get("panic") as? MapNode
    return MoodSettings(
        personalitySpread =
            personality?.get("spread")?.let { number(it, "personality.spread", diagnostics) }
                ?: defaults.personalitySpread,
        emotionThreshold = emotions?.get("threshold")?.let { reader.chance(it) } ?: defaults.emotionThreshold,
        halfLives = halfLives(emotions, reader, diagnostics, defaults),
        panicThreshold = panic?.get("threshold")?.let { reader.chance(it) } ?: defaults.panicThreshold,
        panicBraveryMax = panic?.get("bravery_max")?.let { reader.chance(it) } ?: defaults.panicBraveryMax,
    )
}

private fun halfLives(
    emotions: MapNode?,
    reader: ValueParser,
    diagnostics: MutableList<Diagnostic>,
    defaults: MoodSettings,
): Map<String, Long> {
    val result = defaults.halfLives.toMutableMap()
    emotions?.entries.orEmpty().forEach { (name, entry) ->
        if (name in SETTINGS) return@forEach
        val section = entry.value as? MapNode
        val node = section?.get("half_life")
        if (node == null) {
            wrong(entry.value, "an emotion takes half_life: 30s", diagnostics)
            return@forEach
        }
        val ticks = reader.duration(node)
        if (ticks == null) return@forEach
        if (ticks.value <= 0) {
            wrong(node, "emotions.$name.half_life must be longer than 0", diagnostics)
        } else {
            result[name] = ticks.value
        }
    }
    return result
}

private fun number(
    node: RawNode,
    key: String,
    diagnostics: MutableList<Diagnostic>,
): Double? {
    val value = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
    if (value == null) diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "$key is a number from 0", node.pos)
    return value
}

private fun wrong(
    node: RawNode,
    message: String,
    diagnostics: MutableList<Diagnostic>,
) {
    diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos)
}
