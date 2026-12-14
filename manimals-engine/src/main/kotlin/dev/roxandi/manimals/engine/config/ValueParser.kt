@file:Suppress("TooManyFunctions")

package dev.roxandi.manimals.engine.config

import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.value.ValueRegistry
import dev.roxandi.quill.core.value.ValueType
import dev.roxandi.quill.core.DiagnosticCode as QuillCode

private val CONSTANT = Regex("""\$\{([A-Za-z0-9_.-]+)}""")

/**
 * Reads the values of the game format with the types of Quill [values]. A whole-value `${name}` is replaced by its
 * constant, and a constant is read through this reader as well, so a chain of constants resolves to its end.
 */
class ValueParser(
    private val diagnostics: MutableList<Diagnostic>,
    private val constants: Map<String, RawNode> = emptyMap(),
    val values: ValueRegistry = GAME_VALUES,
) {
    private val reading = LinkedHashSet<String>()

    fun duration(node: RawNode): Ticks? = parse(node) { scalar, at, sink -> gameDuration(scalar.value, at, sink) }

    fun rate(node: RawNode): Rate? = parse(node) { scalar, at, sink -> values.rate.read(scalar, at, sink) }

    fun density(node: RawNode): Density? =
        parse(node) { scalar, at, sink -> values.ratio.read(scalar, at, sink)?.let { Density(it.count, it.per) } }

    fun numberRange(node: RawNode): ValueRange<Double>? =
        parse(node) { scalar, at, sink -> values.numberRange.read(scalar, at, sink) }

    @Suppress("ComplexCondition")
    fun durationRange(node: RawNode): ValueRange<Ticks>? =
        parse(node) { scalar, at, sink ->
            val text = scalar.value
            val from = readTicks(text.substringBefore("..", ""))
            val to = readTicks(text.substringAfter("..", ""))
            if (".." !in text || from == null || to == null || from > to) {
                sink.report(
                    Diagnostic(
                        QuillCode.VALUE_TYPE,
                        "expected a range such as 20s..40s, got " + shown(scalar),
                        at,
                    ),
                )
                null
            } else {
                ValueRange(from, to)
            }
        }

    fun distribution(node: RawNode): Distribution? =
        parse(node) { scalar, at, sink -> values.distribution.read(scalar, at, sink) }

    fun chance(node: RawNode): Double? = parse(node) { scalar, at, sink -> values.chance.read(scalar, at, sink)?.share }

    fun providedId(node: RawNode): ProvidedId? =
        parse(node) { scalar, at, sink ->
            val id = values.id.read(scalar, at, sink)
            val provider = id?.namespace
            if (id != null && provider == null) {
                sink.report(
                    Diagnostic(
                        QuillCode.VALUE_TYPE,
                        "expected provider:id such as minecraft:saddle, got " + shown(scalar),
                        at,
                    ),
                )
            }
            if (id == null || provider == null) null else ProvidedId(provider, id.path)
        }

    fun tag(node: RawNode): String? =
        parse(node) { scalar, at, sink ->
            values.tag.read(scalar, at, sink)?.name
        }

    fun tagName(node: RawNode): String? = tag(node)

    fun formula(node: RawNode): Formula? =
        parse(node) { scalar, at, sink ->
            val text = scalar.value
            if (text.startsWith('=') && text.drop(1).isNotBlank()) {
                Formula(text.drop(1))
            } else {
                sink.report(
                    Diagnostic(
                        QuillCode.VALUE_TYPE,
                        "expected a formula starting with =, got " + shown(scalar),
                        at,
                    ),
                )
                null
            }
        }

    fun integer(node: RawNode): Int? = parse(node) { scalar, at, sink -> values.integer.read(scalar, at, sink) }

    fun positive(node: RawNode): Int? = from(node, 1)

    fun nonNegative(node: RawNode): Int? = from(node, 0)

    fun period(node: RawNode): Ticks? {
        val ticks = duration(node)
        if (ticks != null && ticks.ticks > 0L) return ticks
        if (diagnostics.none { it.pos == node.pos }) {
            diagnostics +=
                Diagnostic(
                    QuillCode.VALUE_TYPE,
                    "expected a duration of at least 1t, got " + shown(node),
                    node.pos,
                )
        }
        return null
    }

    fun decimal(
        node: RawNode,
        minimum: Double,
        message: String,
    ): Double? {
        val number = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }?.value?.let(::readNumber)
        if (number == null || number < minimum) {
            diagnostics += Diagnostic(QuillCode.VALUE_TYPE, message, node.pos)
            return null
        }
        return number
    }

    fun <T> keyword(
        node: RawNode,
        keywords: Map<String, T>,
        message: String,
    ): T? {
        val text = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }?.value
        val value = text?.let { keywords[it] }
        if (value == null) {
            diagnostics += Diagnostic(QuillCode.VALUE_TYPE, message, node.pos)
            return null
        }
        return value
    }

    private fun from(
        node: RawNode,
        minimum: Int,
    ): Int? =
        parse(node) { scalar, at, sink ->
            val value = values.integer.read(scalar, at, sink)
            if (value != null && value < minimum) {
                sink.report(
                    Diagnostic(
                        QuillCode.VALUE_TYPE,
                        "expected a number from $minimum, got " + shown(scalar),
                        at,
                    ),
                )
                null
            } else {
                value
            }
        }

    private fun <T> parse(
        node: RawNode,
        reader: (ScalarNode, SourcePos, DiagnosticSink) -> T?,
    ): T? = parseAt(node, node.pos, reader)

    @Suppress("ReturnCount")
    private fun <T> parseAt(
        node: RawNode,
        at: SourcePos,
        reader: (ScalarNode, SourcePos, DiagnosticSink) -> T?,
    ): T? {
        val name = (node as? ScalarNode)?.let { CONSTANT.matchEntire(it.value) }?.groupValues?.get(1)
        if (name == null) return read(node, at, reader)
        if (!reading.add(name)) {
            diagnostics += Diagnostic(QuillCode.VALUE_TYPE, "the constant \${$name} contains itself", node.pos)
            return null
        }
        return try {
            val constant = constants[name]
            if (constant == null) {
                diagnostics += Diagnostic(QuillCode.UNKNOWN_PARAM, "unknown constant \${$name}", node.pos)
                null
            } else {
                val before = diagnostics.size
                val value = read(constant, at, reader)
                val reference = (constant as? ScalarNode)?.let { CONSTANT.matchEntire(it.value) } != null
                if (value == null && !reference) {
                    for (index in before until diagnostics.size) {
                        val found = diagnostics[index]
                        diagnostics[index] = found.copy(message = "${found.message} (the constant $name)")
                    }
                }
                value
            }
        } finally {
            reading.remove(name)
        }
    }

    private fun <T> read(
        node: RawNode,
        at: SourcePos,
        reader: (ScalarNode, SourcePos, DiagnosticSink) -> T?,
    ): T? {
        val scalar = node as? ScalarNode
        if (scalar == null || scalar.type == ScalarType.NULL || scalar.type == ScalarType.BOOL) {
            diagnostics += Diagnostic(QuillCode.VALUE_TYPE, "expected a single value, got " + shown(node), at)
            return null
        }
        val sink = DiagnosticSink()
        val result = reader(scalar, at, sink)
        diagnostics += sink.diagnostics
        return result
    }

    private fun <T> ValueType<T>.read(
        scalar: ScalarNode,
        at: SourcePos,
        sink: DiagnosticSink,
    ): T? {
        val value = parse(scalar, sink)
        if (value == null && sink.diagnostics.isEmpty()) {
            sink.report(Diagnostic(QuillCode.VALUE_TYPE, "expected " + name + ", got " + shown(scalar), at))
        }
        return value
    }
}

private fun shown(node: RawNode): String = describe(node)

private fun gameDuration(
    text: String,
    at: SourcePos,
    sink: DiagnosticSink,
): Ticks? {
    val ticks = readTicks(text)
    if (ticks == null) {
        sink.report(
            Diagnostic(
                QuillCode.VALUE_TYPE,
                "expected a duration, got \"" + shorten(text) + "\"",
                at,
                "for example: 30s, 20t or 3gd",
            ),
        )
    }
    return ticks
}
