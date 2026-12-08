package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.ScalarType
import dev.roxandi.manimals.engine.config.SourcePos

// Words of Behavior DSL: mechanic, targeter and event names, also namespaced (`dragons:breath`).
private val NAME = Regex("[A-Za-z0-9_.:-]+")
private val ARG_NAME = Regex("[A-Za-z0-9_.-]+")

/** One argument of a word, with the place of its name and of its value. */
internal class Arg(
    val name: String,
    val value: RawNode,
    val keyAt: SourcePos,
    val at: SourcePos,
)

/** A line of Behavior DSL inside one YAML scalar: positions are the YAML column plus the offset. */
internal class Line(
    val text: String,
    val base: SourcePos,
) {
    fun at(offset: Int): SourcePos = SourcePos(base.file, base.line, base.column + offset)

    fun nameAt(offset: Int): MatchResult? = NAME.matchAt(text, offset)

    fun skipSpaces(offset: Int): Int {
        var i = offset
        while (i < text.length && text[i] == ' ') i++
        return i
    }

    /** The index just after the `}` that matches the `{` at [open]. */
    fun closing(open: Int): Int? {
        var depth = 0
        var quote: Char? = null
        for (i in open until text.length) {
            val c = text[i]
            when {
                quote != null -> {
                    if (c == quote) quote = null
                }

                c == '\'' || c == '"' -> {
                    quote = c
                }

                c == '{' -> {
                    depth++
                }

                c == '}' -> {
                    depth--
                    if (depth == 0) return i + 1
                }
            }
        }
        return null
    }

    /**
     * The arguments between [from] and [to], split at commas outside brackets and quotes. Null and one diagnostic
     * on a broken one; the diagnostic points at the broken part.
     */
    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    fun arguments(
        from: Int,
        to: Int,
        wrong: (SourcePos, String) -> Unit,
    ): List<Arg>? {
        if (text.substring(from, to).isBlank()) return emptyList()
        val args = ArrayList<Arg>()
        var start = from
        var depth = 0
        var quote: Char? = null
        for (i in from..to) {
            val c = if (i == to) ',' else text[i]
            when {
                quote != null -> {
                    if (c == quote) quote = null
                }

                c == '\'' || c == '"' -> {
                    quote = c
                }

                c == '[' || c == '{' || c == '(' -> {
                    depth++
                }

                c == ']' || c == '}' || c == ')' -> {
                    depth--
                }

                c == ',' && depth == 0 -> {
                    val arg = argument(start, i, wrong) ?: return null
                    args += arg
                    start = i + 1
                }
            }
            if (depth < 0) {
                wrong(at(i), "unbalanced brackets")
                return null
            }
        }
        if (depth != 0 || quote != null) {
            wrong(at(start), "unbalanced brackets or quotes")
            return null
        }
        return args
    }

    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    private fun argument(
        from: Int,
        to: Int,
        wrong: (SourcePos, String) -> Unit,
    ): Arg? {
        var keyStart = from
        while (keyStart < to && text[keyStart] == ' ') keyStart++
        var keyEnd = keyStart
        while (keyEnd < to && text[keyEnd] != '=' && text[keyEnd] != ' ') keyEnd++
        while (keyEnd < to && text[keyEnd] == ' ') keyEnd++
        if (keyEnd >= to || text[keyEnd] != '=') {
            wrong(at(keyStart), "an argument is written as name=value")
            return null
        }
        val name = text.substring(keyStart, keyEnd)
        if (!ARG_NAME.matches(name)) {
            wrong(at(keyStart), "not an argument name: $name")
            return null
        }
        var valueStart = keyEnd + 1
        while (valueStart < to && text[valueStart] == ' ') valueStart++
        var valueEnd = to
        while (valueEnd > valueStart && text[valueEnd - 1] == ' ') valueEnd--
        if (valueStart == valueEnd) {
            wrong(at(valueStart), "argument $name has no value")
            return null
        }
        var value = text.substring(valueStart, valueEnd)
        val quote = value.first().takeIf { (it == '\'' || it == '"') && value.length > 1 && value.last() == it }
        if (quote != null) {
            valueStart++
            value = value.substring(1, value.length - 1)
        }
        return Arg(name, ScalarNode(value, typeOf(value), at(valueStart)), at(keyStart), at(valueStart))
    }
}

/** The YAML type a piece of a word has, so that the value parser reads it the same way as in a file. */
internal fun typeOf(text: String): ScalarType =
    when {
        text == "true" || text == "false" -> ScalarType.BOOL
        text.toLongOrNull() != null -> ScalarType.INT
        text.toDoubleOrNull() != null -> ScalarType.FLOAT
        else -> ScalarType.STRING
    }
