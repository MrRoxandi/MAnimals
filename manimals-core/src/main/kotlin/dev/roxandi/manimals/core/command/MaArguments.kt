package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.engine.config.TimeUnit
import org.bukkit.Location
import org.bukkit.Server
import org.bukkit.World

// `world,x,y,z` of `--at`.
private const val AT_PARTS = 4

// A gene value with a unit, such as `12gd` or `5t`.
private val DURATION = Regex("""(\d{1,19}(?:\.\d{1,19})?)(t|s|m|h|d|gd)""")

/** The arguments of `/ma` that are not a plain word: the flags, a species id, a gene value and an event value. */
internal class MaArguments(
    private val server: Server,
) {
    /** The rest of [raw] without the `--at world,x,y,z` pair, and the place it names; null when it names none. */
    fun splitAt(raw: List<String>): Pair<List<String>, Location?> {
        val index = raw.indexOf(AT)
        return if (index < 0) raw to null else without(raw, AT) to point(raw.getOrNull(index + 1))
    }

    /** The arguments without [flag] and the value that follows it. */
    fun without(
        raw: List<String>,
        flag: String,
    ): List<String> {
        val index = raw.indexOf(flag)
        if (index < 0) return raw
        return raw.filterIndexed { i, _ -> i != index && i != index + 1 }
    }

    /** A species id; a bare name is in the default namespace. */
    fun speciesId(text: String): NamespacedId? =
        NamespacedId.parse(if (':' in text) text else "${NamespacedId.DEFAULT_NAMESPACE}:$text")

    /** The value of a gene argument, in ticks when the gene is a duration. */
    fun geneValue(
        text: String,
        gene: GeneSpec.Range,
    ): Double? = if (gene.isDuration) duration(text) else text.toDoubleOrNull()?.takeIf { it.isFinite() }

    /** The value of an event argument: a number, a boolean or the text itself. */
    fun eventValue(text: String): Any =
        text.toDoubleOrNull() ?: when (text.lowercase()) {
            "true" -> true
            "false" -> false
            else -> text
        }

    private fun point(text: String?): Location? =
        text
            ?.split(',')
            ?.map(String::trim)
            ?.takeIf { it.size == AT_PARTS }
            ?.let { values -> server.getWorld(values[0])?.let { world -> world to coordinates(values.drop(1)) } }
            ?.let { (world, numbers) -> numbers?.let { Location(world, it[0], it[1], it[2]) } }
            ?.takeIf { inside(it.world, it) }

    private fun coordinates(values: List<String>): List<Double>? {
        val numbers = values.map { it.toDoubleOrNull() }
        return numbers
            .takeIf { it.size == AT_PARTS - 1 && it.all { number -> number != null && number.isFinite() } }
            ?.filterNotNull()
    }

    private fun inside(
        world: World,
        at: Location,
    ): Boolean =
        at.y >= world.minHeight.toDouble() &&
            at.y < world.maxHeight.toDouble() &&
            world.worldBorder.isInside(at)

    private fun duration(text: String): Double? {
        val match = DURATION.matchEntire(text) ?: return null
        val amount = match.groupValues[1].toDoubleOrNull()
        val unit = TimeUnit.entries.firstOrNull { it.symbol == match.groupValues[2] }
        return amount?.let { value -> unit?.let { value * it.ticks } }
    }

    private companion object {
        private const val AT = "--at"
    }
}
