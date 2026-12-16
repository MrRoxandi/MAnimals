package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.modules.rp.domain.Profession
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.YamlLoader
import java.nio.file.Files
import java.nio.file.Path

@Suppress("MagicNumber")
internal class RpRules(
    root: MapNode? = null,
    private val warn: (String) -> Unit = {},
) {
    private fun MapNode?.number(
        key: String,
        default: Double,
        maximum: Double = Double.MAX_VALUE,
        minimum: Double = 0.0,
    ): Double {
        val node = this?.get(key) ?: return default
        val value = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it in minimum..maximum }
        if (value == null) warn("MAnimals: invalid $key, using $default")
        return value ?: default
    }

    private val memory = root?.get("memory") as? MapNode
    private val scars = root?.get("scars") as? MapNode
    private val rp = root?.get("rp") as? MapNode
    val limit = memory.number("max_players", 16.0).toInt()
    val penalty = memory.number("hit_penalty", 0.25)
    val feeding = memory.number("feed_gain", 0.05)
    val affection = memory.number("care_gain", 0.1)
    val minimum = scars.number("min_damage", 8.0)
    val chance = scars.number("chance", 0.25, 1.0)
    val cooldown = rp.number("cooldown_ticks", 1200.0, Int.MAX_VALUE.toDouble()).toLong()
    val trust = rp.number("trust_gain", 1.0)
    val radius = rp.number("emote_radius", 0.0, 128.0)
    val reach = rp.number("hit_radius", 0.6)
    val carrySize = rp.number("carry_size", 0.8)
    private val professions = root?.get("professions") as? MapNode
    val rates = Profession.entries.associateWith { professions.number(it.name.lowercase(), 1.5, 100.0, 1.0) }
    private val work = root?.get("workers") as? MapNode
    val radiusOfWork = work.number("radius", 12.0, 64.0)
    val interval = work.number("interval_ticks", 40.0, Int.MAX_VALUE.toDouble(), 1.0).toLong()
    val spacing = work.number("spacing", 4.0, 64.0)
    val speed = work.number("speed", 1.1, 4.0)
}

internal fun rules(
    path: Path,
    warn: (String) -> Unit,
): RpRules {
    val text = path.resolve("config.yml").takeIf(Files::isRegularFile)?.let(Files::readString)
    return RpRules(text?.let { YamlLoader.load("config.yml", it).root as? MapNode }, warn)
}
