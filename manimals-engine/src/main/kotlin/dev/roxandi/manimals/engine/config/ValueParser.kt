package dev.roxandi.manimals.engine.config

import java.math.BigDecimal

private const val SHOWN_LENGTH = 60
private const val PERCENT = 100.0

// No nested repetition: the input comes from users.
private val DURATION = Regex("""(\d{1,19}(?:\.\d{1,19})?)(t|s|m|h|d|gd)""")
private val NUMBER = Regex("""-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?""")
private val CONSTANT = Regex("""\$\{([A-Za-z0-9_.-]+)}""")
private val NORMAL = Regex("""normal\(([^,()]*),([^,()]*)\)""")
private val WEIGHTED = Regex("""weighted\{([^{}]*)}""")
private val PROVIDER = Regex("[a-z0-9_.-]+")
private val ID_PART = Regex("[a-z0-9_./-]+")
private val TAG = Regex("[a-z0-9_./:-]+")
private val CHOICE = Regex("[A-Za-z0-9_.-]+")

/**
 * The one parser of config values (R-CFG-09). Each function returns null and adds a diagnostic on a wrong value.
 * A value that is exactly `${name}` is replaced by the constant of that name.
 */
class ValueParser(
    private val diagnostics: MutableList<Diagnostic>,
    private val constants: Map<String, RawNode> = emptyMap(),
) {
    fun duration(node: RawNode): Ticks? = parse(node, "a duration such as 30s, 20t or 3gd", ::readDuration)

    fun rate(node: RawNode): Rate? =
        parse(node, "a speed such as 4/h") { text ->
            val amount = readPositive(text.substringBefore('/', ""))
            val per = text.substringAfter('/', "")
            val ticks = TimeUnit.entries.firstOrNull { it.symbol == per }?.let { Ticks(it.ticks) } ?: readDuration(per)
            if (amount == null || ticks == null || ticks.value == 0L) null else Rate(amount, ticks)
        }

    fun density(node: RawNode): Density? =
        parse(node, "a density such as 6/4b") { text ->
            val count = readPositive(text.substringBefore('/', ""))
            val radius = text.substringAfter('/', "").takeIf { it.endsWith('b') }?.let { readPositive(it.dropLast(1)) }
            if (count == null || radius == null || radius == 0.0) null else Density(count, radius)
        }

    fun numberRange(node: RawNode): ValueRange<Double>? =
        parse(node, "a range such as 0.85..1.15") { readRange(it, ::readNumber) }

    fun durationRange(node: RawNode): ValueRange<Ticks>? =
        parse(node, "a range such as 20s..40s") { readRange(it, ::readDuration) }

    fun distribution(node: RawNode): Distribution? =
        parse(node, "normal(mean, deviation) or weighted{a: 3, b: 1}") { readNormal(it) ?: readWeighted(it) }

    /** A share in `0..1`. */
    fun chance(node: RawNode): Double? =
        parse(node, "a chance such as 0.05 or 5%") { text ->
            val share = if (text.endsWith('%')) readNumber(text.dropLast(1))?.div(PERCENT) else readNumber(text)
            share?.takeIf { it in 0.0..1.0 }
        }

    /** An item or a loot table. */
    fun providedId(node: RawNode): ProvidedId? =
        parse(node, "provider:id such as minecraft:saddle") { text ->
            val provider = text.substringBefore(':')
            val id = text.substringAfter(':', "")
            val valid = PROVIDER.matches(provider) && id.split(':').all(ID_PART::matches)
            if (valid) ProvidedId(provider, id) else null
        }

    /** A tag in a tag field: the bare name, `#name` is only for expressions and mechanics. */
    fun tag(node: RawNode): String? = parse(node, "a tag name without #") { it.takeIf(TAG::matches) }

    fun formula(node: RawNode): Formula? =
        parse(node, "a formula starting with =") { text ->
            if (text.startsWith('=') && text.drop(1).isNotBlank()) Formula(text.drop(1)) else null
        }

    private fun <T> parse(
        node: RawNode,
        expected: String,
        read: (String) -> T?,
    ): T? {
        val name = (node as? ScalarNode)?.let { CONSTANT.matchEntire(it.value) }?.groupValues?.get(1)
        // TODO(Q-28): a constant that refers to another constant is a wrong value, not followed.
        val value = if (name == null) node else constants[name]
        val scalar = (value as? ScalarNode)?.takeIf { it.type != ScalarType.NULL && it.type != ScalarType.BOOL }
        val result = scalar?.let { read(it.value) }
        if (result == null) {
            diagnostics +=
                if (value == null) {
                    Diagnostic(DiagnosticCode.UNKNOWN_PARAM, "unknown constant \${$name}", node.pos)
                } else {
                    val from = if (name == null) "" else " from constant \${$name}"
                    val message = "expected $expected, got ${describe(value)}$from"
                    Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos)
                }
        }
        return result
    }
}

private fun describe(value: RawNode) =
    when (value) {
        is ScalarNode -> "\"${shorten(value.value)}\""
        is ListNode -> "a list"
        is MapNode -> "a map"
    }

private fun shorten(text: String) = if (text.length > SHOWN_LENGTH) text.take(SHOWN_LENGTH) + "…" else text

private fun readNumber(text: String): Double? = text.takeIf(NUMBER::matches)?.toDouble()?.takeIf { it.isFinite() }

private fun readPositive(text: String): Double? = readNumber(text)?.takeIf { it >= 0 }

private fun readDuration(text: String): Ticks? {
    val match = DURATION.matchEntire(text)
    val ticks =
        match?.destructured?.let { (number, symbol) ->
            BigDecimal(number) * BigDecimal(TimeUnit.entries.first { it.symbol == symbol }.ticks)
        }
    // TODO(Q-28): a part of a tick is refused rather than rounded.
    val whole = ticks != null && ticks.stripTrailingZeros().scale() <= 0 && ticks <= BigDecimal(Long.MAX_VALUE)
    return when {
        // TODO(Q-27): a bare 0 has no unit, but species/horse.yml uses it.
        text == "0" -> Ticks(0)

        whole -> Ticks(ticks.toLong())

        else -> null
    }
}

private fun <T : Comparable<T>> readRange(
    text: String,
    read: (String) -> T?,
): ValueRange<T>? {
    val from = read(text.substringBefore("..", ""))
    val to = read(text.substringAfter("..", ""))
    return if (from == null || to == null || from > to) null else ValueRange(from, to)
}

private fun readNormal(text: String): Distribution? {
    val (first, second) = NORMAL.matchEntire(text)?.destructured ?: return null
    val mean = readNumber(first.trim())
    val deviation = readPositive(second.trim())
    return if (mean == null || deviation == null) null else Distribution.Normal(mean, deviation)
}

private fun readWeighted(text: String): Distribution? {
    val (body) = WEIGHTED.matchEntire(text)?.destructured ?: return null
    val parts = body.split(',')
    val weights =
        parts
            .mapNotNull { part ->
                val choice = part.substringBefore(':', "").trim()
                val weight = readPositive(part.substringAfter(':', "").trim())
                if (CHOICE.matches(choice) && weight != null) choice to weight else null
            }.toMap()
    // Fewer weights than parts means a bad or a repeated entry.
    val valid = weights.size == parts.size && weights.values.any { it > 0 }
    return if (valid) Distribution.Weighted(weights) else null
}
