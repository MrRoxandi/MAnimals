package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.AnyType
import dev.roxandi.manimals.engine.config.ChoiceType
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.ListNode
import dev.roxandi.manimals.engine.config.ListType
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.ScalarType
import dev.roxandi.manimals.engine.config.SchemaType
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.config.ValueType
import dev.roxandi.manimals.engine.config.closest
import dev.roxandi.manimals.engine.config.readNumber
import dev.roxandi.manimals.engine.config.shorten
import dev.roxandi.manimals.engine.expr.CompiledExpr
import dev.roxandi.manimals.engine.expr.ExpressionCompiler

private val PLAIN_WORD = Regex("[A-Za-z0-9_.:-]+")

/**
 * Reads action lines (DSL §6) and the words inside them: the mechanic and its arguments, the targeter, the condition
 * and the delay. Every mistake is a diagnostic at the argument it belongs to, never an exception.
 */
@Suppress("ReturnCount", "TooManyFunctions", "CyclomaticComplexMethod")
internal class ActionParser(
    private val diagnostics: MutableList<Diagnostic>,
    private val registries: BehaviorRegistries,
    private val expressions: ExpressionCompiler,
    private val values: ValueParser,
) {
    fun actions(node: RawNode?): List<Action> {
        if (node == null) return emptyList()
        val items = (node as? ListNode)?.items ?: listOf(node)
        return items.mapNotNull(::action)
    }

    fun action(node: RawNode): Action? =
        when (node) {
            is ScalarNode -> {
                short(Line(node.value, node.pos))
            }

            is MapNode -> {
                long(node)
            }

            is ListNode -> {
                wrong(node.pos, "an action is a line or a map, not a list")
            }
        }

    /** The event of `on:`; `signal:panic` is the event `signal` with `name=panic` (R-BHV-14). */
    fun event(node: RawNode): Call? {
        val scalar = node as? ScalarNode ?: return wrong(node.pos, "an event is a name, such as damaged")
        val line = Line(scalar.value, scalar.pos)
        val parsed = event(line, line.skipSpaces(0)) ?: return null
        val rest = line.skipSpaces(parsed.second)
        if (rest < line.text.length) {
            return wrong(line.at(rest), "unexpected \"${shorten(line.text.substring(rest))}\" after the event")
        }
        return parsed.first
    }

    fun condition(
        text: String,
        at: SourcePos,
    ): CompiledExpr<Boolean>? = expressions.condition(text, at, diagnostics)

    fun formula(
        text: String,
        at: SourcePos,
    ): CompiledExpr<Double>? = expressions.formula(text, at, diagnostics)

    fun duration(node: RawNode): Ticks? = values.duration(node)

    fun durationRange(node: RawNode): ValueRange<Ticks>? = values.durationRange(node)

    fun chance(node: RawNode): Double? = values.chance(node)

    /** A word without a registry, such as the goal of a state: arguments stay as written. */
    fun loose(node: RawNode): Call? {
        val scalar = node as? ScalarNode ?: return wrong(node.pos, "a goal is written as name{args}")
        val line = Line(scalar.value, scalar.pos)
        val start = line.skipSpaces(0)
        val match = line.nameAt(start) ?: return wrong(line.at(start), "expected a word")
        var end = match.range.last + 1
        val args = LinkedHashMap<String, Any>()
        if (end < line.text.length && line.text[end] == '{') {
            val close = line.closing(end) ?: return wrong(line.at(end), "unbalanced {")
            val parsed = line.arguments(end + 1, close - 1) { at, message -> wrong(at, message) } ?: return null
            parsed.forEach { args[it.name] = looseValue(it.value) }
            end = close
        }
        val rest = line.skipSpaces(end)
        if (rest < line.text.length) {
            return wrong(line.at(rest), "unexpected \"${shorten(line.text.substring(rest))}\"")
        }
        return Call(match.value, args, line.base)
    }

    // A goal takes lists written as `[a, b]`, like the arguments of a mechanic after substitution.
    private fun looseValue(node: RawNode): Any {
        val text = (node as ScalarNode).value
        return if (text.startsWith('[') && text.endsWith(']')) {
            text
                .substring(1, text.length - 1)
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        } else {
            text
        }
    }

    private fun short(line: Line): Action? {
        val mechanic = word(line, line.skipSpaces(0), registries.mechanics, "mechanic") ?: return null
        var at = line.skipSpaces(mechanic.second)
        var targeter: Call? = null
        if (at < line.text.length && line.text[at] == '@') {
            val parsed = word(line, at + 1, registries.targeters, "targeter") ?: return null
            targeter = parsed.first
            at = line.skipSpaces(parsed.second)
        }
        var condition: CompiledExpr<Boolean>? = null
        if (at < line.text.length && line.text[at] == '?') {
            val from = line.skipSpaces(at + 1)
            val to = endOfDelay(line, from)
            if (from == to) return wrong(line.at(from), "empty condition")
            condition = condition(line.text.substring(from, to), line.at(from)) ?: return null
            at = line.skipSpaces(to)
        }
        var delay: Ticks? = null
        if (at < line.text.length && line.text[at] == '~') {
            val from = line.skipSpaces(at + 1)
            val text = line.text.substring(from)
            delay = duration(ScalarNode(text, typeOf(text), line.at(from))) ?: return null
            at = line.text.length
        }
        at = line.skipSpaces(at)
        if (at < line.text.length) {
            return wrong(line.at(at), "unexpected \"${shorten(line.text.substring(at))}\"")
        }
        return Action(mechanic.first, targeter, condition, delay, line.base)
    }

    private fun long(map: MapNode): Action? {
        val node = map["mechanic"]
        val name = (node as? ScalarNode)?.value
        if (node == null) {
            missing(map.pos, "mechanic")
            return null
        }
        if (name == null || !PLAIN_WORD.matches(name)) return wrong(node.pos, "a mechanic is a name, such as sound")
        val word = registries.mechanics.find(name) ?: return unknown(registries.mechanics, name, node.pos, "mechanic")
        if (!registries.mechanics.available(word)) return absent(word, node.pos)
        var target: RawNode? = null
        var guard: RawNode? = null
        var delay: RawNode? = null
        val args = ArrayList<Arg>()
        map.entries.forEach { (key, entry) ->
            when (key) {
                "mechanic" -> Unit
                "target" -> target = entry.value
                "if" -> guard = entry.value
                "delay" -> delay = entry.value
                else -> args += Arg(key, entry.value, entry.key.pos, entry.value.pos)
            }
        }
        val checked = arguments(registries.mechanics, word, args, node.pos)
        val targeter =
            target?.let {
                val scalar = it as? ScalarNode
                if (scalar == null) return wrong(it.pos, "a target is written as @name{args}")
                val line = Line(scalar.value, scalar.pos)
                val start = line.skipSpaces(if (line.text.startsWith('@')) 1 else 0)
                val parsed = word(line, start, registries.targeters, "targeter") ?: return null
                val rest = line.skipSpaces(parsed.second)
                if (rest < line.text.length) {
                    return wrong(
                        line.at(rest),
                        "unexpected \"${shorten(line.text.substring(rest))}\" after the targeter",
                    )
                }
                parsed.first
            }
        val condition =
            guard?.let {
                val text = (it as? ScalarNode)?.value
                if (text == null) return wrong(it.pos, "a condition is a text")
                condition(text, it.pos) ?: return null
            }
        val parsedDelay = delay?.let { duration(it) ?: return null }
        return Action(Call(name, checked, node.pos), targeter, condition, parsedDelay, map.pos)
    }

    private fun word(
        line: Line,
        start: Int,
        words: BehaviorWords,
        what: String,
    ): Pair<Call, Int>? {
        val match = line.nameAt(start)
        if (match == null) return wrong(line.at(start), "expected a $what")
        val id = match.value
        val word = words.find(id) ?: return unknown(words, id, line.at(start), what)
        if (!words.available(word)) return absent(word, line.at(start))
        var end = match.range.last + 1
        val args =
            if (end < line.text.length && line.text[end] == '{') {
                val close = line.closing(end) ?: return wrong(line.at(end), "unbalanced {")
                val parsed =
                    line.arguments(end + 1, close - 1) { at, message -> wrong(at, message) }
                        ?: return null
                end = close
                arguments(words, word, parsed, line.at(start))
            } else {
                emptyMap()
            }
        return Call(id, args, line.at(start)) to end
    }

    private fun event(
        line: Line,
        start: Int,
    ): Pair<Call, Int>? {
        val match = line.nameAt(start)
        if (match == null) return wrong(line.at(start), "expected an event")
        val whole = match.value
        var id = whole
        var name: Arg? = null
        var word = registries.events.find(id)
        if (word == null && ':' in whole) {
            id = whole.substringBefore(':')
            word = registries.events.find(id)
            val at = line.at(start + id.length)
            name =
                Arg(
                    "name",
                    ScalarNode(whole.substringAfter(':'), ScalarType.STRING, line.at(start + id.length + 1)),
                    at,
                    at,
                )
        }
        if (word == null) return unknown(registries.events, whole, line.at(start), "event")
        if (!registries.events.available(word)) return absent(word, line.at(start))
        var end = match.range.last + 1
        val args =
            if (end < line.text.length && line.text[end] == '{') {
                val close = line.closing(end) ?: return wrong(line.at(end), "unbalanced {")
                val parsed =
                    line.arguments(end + 1, close - 1) { at, message -> wrong(at, message) }
                        ?: return null
                end = close
                parsed
            } else {
                emptyList()
            }
        return Call(
            id,
            arguments(registries.events, word, args + listOfNotNull(name), line.at(start)),
            line.at(start),
        ) to
            end
    }

    private fun arguments(
        words: BehaviorWords,
        word: BehaviorWord,
        args: List<Arg>,
        callAt: SourcePos,
    ): Map<String, Any> {
        val result = LinkedHashMap<String, Any>()
        val handled = HashSet<String>()
        args.forEach { arg ->
            handled += arg.name
            val field = word.args.fields[arg.name]
            when {
                field == null -> {
                    diagnostics +=
                        Diagnostic(
                            DiagnosticCode.UNKNOWN_KEY,
                            "unknown argument \"${shorten(arg.name)}\"",
                            arg.keyAt,
                            closest(arg.name, word.args.fields.keys)?.let { "did you mean \"$it\"?" },
                        )
                }

                words.missing(field.plugin) -> {
                    diagnostics +=
                        Diagnostic(
                            DiagnosticCode.MISSING_PLUGIN,
                            "\"${shorten(arg.name)}\" needs the plugin ${field.plugin}",
                            arg.keyAt,
                        )
                }

                else -> {
                    value(arg.value, field.type)?.let { result[arg.name] = it }
                }
            }
        }
        word.args.fields.forEach { (name, field) ->
            if (field.required && name !in handled) missing(callAt, name)
        }
        return result
    }

    private fun value(
        node: RawNode,
        type: SchemaType,
    ): Any? =
        when (type) {
            AnyType -> {
                scalar(node)?.value
            }

            is ListType -> {
                list(node)
            }

            is ChoiceType -> {
                val text = scalar(node)?.value
                if (text == null) {
                    wrong(node.pos, "expected a single value")
                } else if (text !in type.options) {
                    wrong(node.pos, "expected one of ${type.options.joinToString()}, got \"${shorten(text)}\"")
                } else {
                    text
                }
            }

            is ValueType -> {
                scalarValue(node, type)
            }

            else -> {
                scalar(node)?.value
            }
        }

    private fun list(node: RawNode): List<String>? =
        when (node) {
            is ListNode -> {
                val items = node.items.map { (it as? ScalarNode)?.value }
                if (items.any { it == null }) {
                    wrong(node.pos, "expected a list of values")
                } else {
                    items.filterNotNull()
                }
            }

            is ScalarNode -> {
                val text = node.value
                if (text.startsWith('[') && text.endsWith(']')) {
                    text
                        .substring(1, text.length - 1)
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                } else {
                    listOf(text)
                }
            }

            is MapNode -> {
                wrong(node.pos, "expected a list of values")
            }
        }

    private fun scalarValue(
        node: RawNode,
        type: ValueType,
    ): Any? {
        val scalar = scalar(node) ?: return wrong(node.pos, "expected a single value")
        return when (type) {
            ValueType.TEXT -> scalar.value
            ValueType.BOOL -> scalar.value.toBooleanStrictOrNull() ?: wrong(node.pos, "expected true or false")
            ValueType.INT -> scalar.value.toLongOrNull() ?: wrong(node.pos, "expected a whole number")
            ValueType.NUMBER -> readNumber(scalar.value) ?: wrong(node.pos, "expected a number")
            ValueType.DURATION -> values.duration(node)
            ValueType.RATE -> values.rate(node)
            ValueType.DENSITY -> values.density(node)
            ValueType.NUMBER_RANGE -> values.numberRange(node)
            ValueType.DURATION_RANGE -> values.durationRange(node)
            ValueType.DISTRIBUTION -> values.distribution(node)
            ValueType.CHANCE -> values.chance(node)
            ValueType.ID -> values.providedId(node)?.let { scalar.value }
            ValueType.TAG -> values.tag(node)
            ValueType.FORMULA -> values.formula(node)?.source
        }
    }

    private fun scalar(node: RawNode): ScalarNode? = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }

    private fun endOfDelay(
        line: Line,
        from: Int,
    ): Int {
        var depth = 0
        var quote: Char? = null
        var i = from
        while (i < line.text.length) {
            val c = line.text[i]
            when {
                quote != null -> if (c == quote) quote = null
                c == '\'' || c == '"' -> quote = c
                c == '[' || c == '(' || c == '{' -> depth++
                c == ']' || c == ')' || c == '}' -> depth--
                c == '~' && depth == 0 -> return i
            }
            i++
        }
        return line.text.length
    }

    private fun unknown(
        words: BehaviorWords,
        id: String,
        at: SourcePos,
        what: String,
    ): Nothing? {
        diagnostics +=
            Diagnostic(
                DiagnosticCode.UNKNOWN_ACTION,
                "unknown $what \"${shorten(id)}\"",
                at,
                closest(id, words.ids)?.let { "did you mean \"$it\"?" },
            )
        return null
    }

    private fun absent(
        word: BehaviorWord,
        at: SourcePos,
    ): Nothing? {
        diagnostics +=
            Diagnostic(
                DiagnosticCode.MISSING_PLUGIN,
                "\"${shorten(word.id)}\" needs the plugin ${word.plugin}",
                at,
            )
        return null
    }

    private fun missing(
        at: SourcePos,
        name: String,
    ) {
        diagnostics += Diagnostic(DiagnosticCode.MISSING_KEY, "missing \"$name\"", at)
    }

    private fun wrong(
        at: SourcePos,
        message: String,
    ): Nothing? {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, at)
        return null
    }
}
