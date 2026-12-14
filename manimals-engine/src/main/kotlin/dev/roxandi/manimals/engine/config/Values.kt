package dev.roxandi.manimals.engine.config

import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.value.QDuration
import dev.roxandi.quill.core.value.QRange
import dev.roxandi.quill.core.value.ValueRegistry
import dev.roxandi.quill.core.value.ValueSchema
import dev.roxandi.quill.core.value.ValueType
import java.math.BigDecimal

typealias Ticks = QDuration
typealias ValueRange<T> = QRange<T>
typealias Rate = dev.roxandi.quill.core.value.Rate
typealias Distribution = dev.roxandi.quill.core.value.Distribution

/** A duration in server ticks, written with the units of [TimeUnit]: `30s`, `20t` or `3gd`. */
@Suppress("MagicNumber")
enum class TimeUnit(
    val symbol: String,
    val ticks: Long,
) {
    // The order is the preference of the formatter. `d` is a real day, also for ages and pregnancy.
    DAY("d", 1_728_000L),
    HOUR("h", 72_000L),
    GAME_DAY("gd", 24_000L),
    MINUTE("m", 1_200L),
    SECOND("s", 20L),
    TICK("t", 1L),
}

/** The shortest config text of this duration, with the longest unit that divides it. */
fun QDuration.format(): String {
    val unit = TimeUnit.entries.firstOrNull { ticks != 0L && ticks % it.ticks == 0L } ?: TimeUnit.TICK
    return "${ticks / unit.ticks}${unit.symbol}"
}

/** [count] within [radius] blocks, such as `6/4b`. */
data class Density(
    val count: Double,
    val radius: Double,
)

/** `provider:id` of an item or a loot table; the id may contain further colons. */
data class ProvidedId(
    val provider: String,
    val id: String,
)

/** The text of a `=…` formula without the `=`, compiled later by the expression engine. */
data class Formula(
    val source: String,
)

/** The shortest config text of a rate, such as `4/h`. */
fun Rate.format(): String {
    val unit = TimeUnit.entries.firstOrNull { it.ticks == per.ticks }
    return "${amount.toString().removeSuffix(".0")}/${unit?.symbol ?: per.format()}"
}

/** Complete ticks that fit a Long, which is what the game format allows. */
private val MAX_TICKS: BigDecimal = BigDecimal.valueOf(Long.MAX_VALUE)

/**
 * The game duration: whole ticks of the full Long range, which Quill durations cannot hold in milliseconds. A text of
 * several parts such as `1h30m` is read like a Quill duration, so every Quill text is a game text too.
 */
object TicksValueType : ValueType<QDuration> {
    override val name: String = "ticks"

    override val schema: ValueSchema =
        ValueSchema("string", "A duration such as 30s, 20t, 1h30m or 3gd.")

    override fun parse(
        node: RawNode,
        sink: DiagnosticSink,
    ): QDuration? {
        val text = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }?.value
        val parsed = text?.let(::readTicks)
        if (parsed == null) {
            val shown = describe(node)
            sink.report(
                Diagnostic(
                    dev.roxandi.quill.core.DiagnosticCode.VALUE_TYPE,
                    "expected a duration, got $shown",
                    node.pos,
                    "for example: 30s, 20t or 3gd",
                ),
            )
        }
        return parsed
    }

    override fun format(value: QDuration): String = value.format()
}

/** The value types of MAnimals over the built-in ones of Quill, with the game units. */
fun gameValues(): ValueRegistry =
    ValueRegistry().apply {
        registerDurationUnit("gd", TimeUnit.GAME_DAY.ticks)
        registerRatioUnit("b")
        register(TicksValueType)
    }

/** Reads a game duration of the full Long tick range: `30s`, `20t`, `1h30m` or `3gd`; null for a wrong text. */
@Suppress("ReturnCount")
fun readTicks(text: String): QDuration? {
    if (text == "0") return QDuration(0)
    var end = 0
    var total = BigDecimal.ZERO
    for (part in TICKS_PART.findAll(text)) {
        val unit = TimeUnit.entries.firstOrNull { it.symbol == part.groupValues[2] }
        if (part.range.first != end || unit == null) return null
        total += BigDecimal(part.groupValues[1]) * BigDecimal(unit.ticks)
        end = part.range.last + 1
    }
    val whole = total.takeIf { end > 0 && end == text.length && it <= MAX_TICKS }
    return whole?.takeIf { it.stripTrailingZeros().scale() <= 0 }?.let { QDuration(it.toLong()) }
}

private val TICKS_PART = Regex("""(\d{1,19}(?:\.\d{1,19})?)([a-z]+)""")

private val DURATION_NUMBER = Regex("""-?\d+(?:\.\d+)?""")

internal val NUMBER = Regex("""-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?""")

/** Amounts of a rate per one server tick. */
val Rate.perTick: Double get() = amount / per.ticks

/** The known name closest to [name], within an edit distance of two, for a hint. */
fun closest(
    name: String,
    known: Collection<String>,
): String? =
    known
        .map { it to distance(name, it) }
        .filter { it.second <= 2 }
        .minByOrNull { it.second }
        ?.first

private fun distance(
    a: String,
    b: String,
): Int {
    var previous = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val current = IntArray(b.length + 1)
        current[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
        }
        previous = current
    }
    return previous[b.length]
}

internal fun readNumber(text: String): Double? = text.takeIf(NUMBER::matches)?.toDouble()?.takeIf { it.isFinite() }

internal fun describe(value: RawNode): String =
    when (value) {
        is ScalarNode -> "\"${shorten(value.value)}\""
        is ListNode -> "a list"
        is MapNode -> "a map"
    }

internal fun shorten(text: String): String = if (text.length > SHOWN_TEXT) text.take(SHOWN_TEXT) + "…" else text

private const val SHOWN_TEXT = 60

/** The one registry of the game types and units, shared by every reader of the config. */
val GAME_VALUES: ValueRegistry = gameValues()

/** The value types the game vocabulary names in behavior words, over the registry of Quill. */
object ValueType {
    private val values = GAME_VALUES

    val TEXT: ValueType<String> = values.text
    val BOOL: ValueType<Boolean> = values.boolean
    val INT: ValueType<Int> = values.integer
    val NUMBER: ValueType<Double> = values.decimal
    val DURATION: ValueType<QDuration> = TicksValueType
    val RATE: ValueType<Rate> = values.rate
    val NUMBER_RANGE: ValueType<QRange<Double>> = values.numberRange
    val DURATION_RANGE: ValueType<QRange<QDuration>> = values.durationRange
    val DISTRIBUTION: ValueType<Distribution> = values.distribution
    val CHANCE: ValueType<dev.roxandi.quill.core.value.Chance> = values.chance
    val ID: ValueType<dev.roxandi.quill.core.value.QId> = values.id
    val TAG: ValueType<dev.roxandi.quill.core.value.QTag> = values.tag
    val DENSITY: ValueType<Density> = DensityValueType
    val FORMULA: ValueType<Formula> = FormulaValueType
}

/** The game density `6/4b`, over the ratio type of Quill. */
object DensityValueType : ValueType<Density> {
    override val name: String = "density"

    override val schema: ValueSchema = ValueSchema("string", "A count per an amount of blocks, such as 6/4b.")

    override fun parse(
        node: RawNode,
        sink: DiagnosticSink,
    ): Density? = GAME_VALUES.ratio.parse(node, sink)?.let { Density(it.count, it.per) }

    override fun format(value: Density): String = "${number(value.count)}/${number(value.radius)}b"

    private fun number(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
}

/** The text of a `=…` formula; the expression compiler reads it later. */
object FormulaValueType : ValueType<Formula> {
    override val name: String = "formula"

    override val schema: ValueSchema = ValueSchema("string", "A formula starting with =.")

    override fun parse(
        node: RawNode,
        sink: DiagnosticSink,
    ): Formula? {
        val text = (node as? ScalarNode)?.value
        if (text != null && text.startsWith('=') && text.drop(1).isNotBlank()) return Formula(text.drop(1))
        sink.report(
            Diagnostic(
                dev.roxandi.quill.core.DiagnosticCode.VALUE_TYPE,
                "expected a formula starting with =",
                node.pos,
            ),
        )
        return null
    }

    override fun format(value: Formula): String = "=${value.source}"
}
