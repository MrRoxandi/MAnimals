package dev.roxandi.manimals.engine.config

import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.value.ValueRegistry
import dev.roxandi.quill.core.value.ValueType
import java.math.BigDecimal
import dev.roxandi.quill.core.value.Distribution as QuillDistribution

private const val SHOWN_LENGTH = 60
private val NUMBER = Regex("""-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?""")
private val CONSTANT = Regex("""\$\{([A-Za-z0-9_.-]+)}""")
private val SINGLE_DURATION = Regex("""(\d{1,19}(?:\.\d{1,19})?)(t|s|m|h|d|gd)""")
private val values =
    ValueRegistry().apply {
        registerRatioUnit("b")
    }

/** Resolve constants before parsing, keeping errors at the use site. */
class ValueParser(
    private val diagnostics: MutableList<Diagnostic>,
    private val constants: Map<String, RawNode> = emptyMap(),
) {
    fun duration(node: RawNode): Ticks? = parse(node, "a duration such as 30s, 20t or 3gd") { readTicks(it.value) }

    fun rate(node: RawNode): Rate? =
        parse(node, "a speed such as 4/h") {
            val amount = readNumber(it.value.substringBefore('/', ""))?.takeIf { n -> n >= 0 }
            val per = it.value.substringAfter('/', "")
            val ticks =
                TimeUnit.entries.firstOrNull { unit -> unit.symbol == per }?.let { unit -> Ticks(unit.ticks) }
                    ?: readTicks(per)
            if (amount == null || ticks == null || ticks.value == 0L) null else Rate(amount, ticks)
        }

    fun density(node: RawNode): Density? =
        parse(node, "a density such as 6/4b") {
            it.read(values.ratio)?.let { ratio ->
                Density(ratio.count, ratio.per)
            }
        }

    fun numberRange(node: RawNode): ValueRange<Double>? =
        parse(node, "a range such as 0.85..1.15") {
            it.read(values.numberRange)?.let { range ->
                ValueRange(range.from, range.to)
            }
        }

    fun durationRange(node: RawNode): ValueRange<Ticks>? =
        parse(node, "a range such as 20s..40s") {
            val from = readTicks(it.value.substringBefore("..", ""))
            val to = readTicks(it.value.substringAfter("..", ""))
            if (from == null || to == null || from > to) null else ValueRange(from, to)
        }

    fun distribution(node: RawNode): Distribution? =
        parse(node, "normal(mean, deviation) or weighted{a: 3, b: 1}") {
            when (val parsed = it.read(values.distribution)) {
                is QuillDistribution.Normal -> Distribution.Normal(parsed.mean, parsed.deviation)
                is QuillDistribution.Weighted -> Distribution.Weighted(parsed.weights)
                else -> null
            }
        }

    fun chance(node: RawNode): Double? = parse(node, "a chance such as 0.05 or 5%") { it.read(values.chance)?.share }

    fun providedId(node: RawNode): ProvidedId? =
        parse(node, "provider:id such as minecraft:saddle") {
            val id = it.read(values.id)
            id?.namespace?.let { provider -> ProvidedId(provider, id.path) }
        }

    fun tag(node: RawNode): String? =
        parse(node, "a tag name without #") { it.copy(value = "#${it.value}").read(values.tag)?.name }

    fun formula(node: RawNode): Formula? =
        parse(node, "a formula starting with =") {
            val text = it.value
            if (text.startsWith('=') && text.drop(1).isNotBlank()) Formula(text.drop(1)) else null
        }

    private fun <T> parse(
        node: RawNode,
        expected: String,
        read: (ScalarNode) -> T?,
    ): T? {
        val name = (node as? ScalarNode)?.let { CONSTANT.matchEntire(it.value) }?.groupValues?.get(1)
        val value = if (name == null) node else constants[name]
        val scalar = (value as? ScalarNode)?.takeIf { it.type != ScalarType.NULL && it.type != ScalarType.BOOL }
        val result = scalar?.let(read)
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

private fun <T> ScalarNode.read(type: ValueType<T>): T? = type.parse(this, DiagnosticSink())

// Game durations cover Long.MAX_VALUE ticks; Quill durations must also fit in Long milliseconds.
private fun readTicks(text: String): Ticks? {
    if (text == "0") return Ticks(0)
    return SINGLE_DURATION.matchEntire(text)?.destructured?.let { (number, symbol) ->
        val ticks = BigDecimal(number) * BigDecimal(TimeUnit.entries.first { it.symbol == symbol }.ticks)
        ticks
            .takeIf {
                it.stripTrailingZeros().scale() <= 0 && it <=
                    BigDecimal(
                        Long.MAX_VALUE,
                    )
            }?.let { Ticks(it.toLong()) }
    }
}

internal fun describe(value: RawNode) =
    when (value) {
        is ScalarNode -> "\"${shorten(value.value)}\""
        is ListNode -> "a list"
        is MapNode -> "a map"
    }

internal fun shorten(text: String) = if (text.length > SHOWN_LENGTH) text.take(SHOWN_LENGTH) + "…" else text

internal fun readNumber(text: String): Double? = text.takeIf(NUMBER::matches)?.toDouble()?.takeIf { it.isFinite() }
