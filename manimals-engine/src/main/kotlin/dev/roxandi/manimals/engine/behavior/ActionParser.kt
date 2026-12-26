package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.config.ValueType
import dev.roxandi.manimals.engine.config.closest
import dev.roxandi.manimals.engine.config.readNumber
import dev.roxandi.manimals.engine.config.shorten
import dev.roxandi.manimals.engine.expr.CompiledExpr
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.quill.actions.ActionArgument
import dev.roxandi.quill.actions.ActionLine
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.value.ValueType as QuillValueType

private val PLAIN_WORD = Regex("[A-Za-z0-9_.:-]+")

// `delay{2s}` or `delay{time=2s}`, a line of its own that moves what follows it.
private val DELAY = Regex("""\s*delay\{\s*(?:time\s*=\s*)?([^}\s]+)\s*}\s*""")

private val FLOWS = listOf("sequence", "random", "chance", "repeat", "if")

// `repeat` is unrolled at load, so it has a limit.
private const val MAX_REPEAT = 100

private val PAPI = Regex("""'(?:\\.|[^'\\]++)*+'|\bpapi\s*\(\s*'((?:\\.|[^'\\]++)*+)'""")
private val ESCAPE = Regex("""\\(.)""")

/** Reads action lines (DSL §6) and the words inside them with the lexer of quill-actions. */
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
        var offset = 0L
        return items.mapNotNull { item ->
            val delay = (item as? ScalarNode)?.let { DELAY.matchEntire(it.value) }
            if (delay != null) {
                val text = delay.groupValues[1]
                offset += duration(ScalarNode(text, ScalarType.STRING, item.pos))?.ticks ?: 0
                null
            } else {
                action(item)?.later(offset)
            }
        }
    }

    fun action(node: RawNode): Action? =
        when (node) {
            is ScalarNode -> {
                short(ActionLine(node.value, node.pos))
            }

            is MapNode -> {
                val flow = FLOWS.firstOrNull { it in node.entries }
                if (flow != null && "mechanic" !in node.entries) flow(flow, node) else long(node)
            }

            is ListNode -> {
                wrong(node.pos, "an action is a line or a map, not a list")
            }
        }

    /** The event of `on:`; `signal:panic` is the event `signal` with `name=panic` (R-BHV-14). */
    fun event(node: RawNode): Call? {
        val scalar = node as? ScalarNode ?: return wrong(node.pos, "an event is a name, such as damaged")
        val line = ActionLine(scalar.value, scalar.pos)
        val parsed = event(line, line.skipSpaces(0)) ?: return null
        val rest = line.skipSpaces(parsed.second)
        if (rest < line.text.length) {
            return wrong(line.at(rest), "unexpected \"${shorten(line.text.substring(rest))}\" after the event")
        }
        return parsed.first
    }

    val placeholders = mutableSetOf<String>()

    private fun <T : Any> capture(expression: CompiledExpr<T>?): CompiledExpr<T>? {
        if (expression != null) {
            PAPI.findAll(expression.jexl).forEach {
                it.groups[1]?.let { literal -> placeholders += ESCAPE.replace(literal.value, "$1") }
            }
        }
        return expression
    }

    fun condition(
        text: String,
        at: SourcePos,
    ): CompiledExpr<Boolean>? = capture(expressions.condition(text, at, diagnostics))

    fun formula(
        text: String,
        at: SourcePos,
    ): CompiledExpr<Double>? = capture(expressions.formula(text, at, diagnostics))

    fun duration(node: RawNode): Ticks? = values.duration(node)

    fun durationRange(node: RawNode): ValueRange<Ticks>? = values.durationRange(node)

    fun chance(node: RawNode): Double? = values.chance(node)

    /** The `goal:` of a state: checked against the registry of goals when there is one. */
    fun goal(node: RawNode): Call? {
        val goals = registries.goals ?: return loose(node)
        val scalar = node as? ScalarNode ?: return wrong(node.pos, "a goal is written as name{args}")
        val line = ActionLine(scalar.value, scalar.pos)
        val parsed = word(line, line.skipSpaces(0), goals, "goal") ?: return null
        val rest = line.skipSpaces(parsed.second)
        if (rest < line.text.length) {
            return wrong(line.at(rest), "unexpected \"${shorten(line.text.substring(rest))}\"")
        }
        return parsed.first
    }

    /** A word without a registry: arguments stay as written. */
    fun loose(node: RawNode): Call? {
        val scalar = node as? ScalarNode ?: return wrong(node.pos, "a goal is written as name{args}")
        val line = ActionLine(scalar.value, scalar.pos)
        val start = line.skipSpaces(0)
        val match = line.wordAt(start) ?: return wrong(line.at(start), "expected a word")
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

    private fun short(line: ActionLine): Action? {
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
            delay = duration(ScalarNode(text, ScalarType.STRING, line.at(from))) ?: return null
            at = line.text.length
        }
        at = line.skipSpaces(at)
        if (at < line.text.length) {
            return wrong(line.at(at), "unexpected \"${shorten(line.text.substring(at))}\"")
        }
        if (movesNowhere(mechanic.first, targeter)) return wrong(line.base, ownOnly(mechanic.first))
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
        val args = ArrayList<ActionArgument>()
        map.entries.forEach { (key, entry) ->
            when (key) {
                "mechanic" -> Unit
                "target" -> target = entry.value
                "if" -> guard = entry.value
                "delay" -> delay = entry.value
                else -> args += ActionArgument(key, entry.value, entry.key.pos)
            }
        }
        val checked = arguments(registries.mechanics, word, args, node.pos)
        val targeter =
            target?.let {
                val scalar = it as? ScalarNode
                if (scalar == null) return wrong(it.pos, "a target is written as @name{args}")
                val line = ActionLine(scalar.value, scalar.pos)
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
        val call = Call(name, checked, node.pos)
        if (movesNowhere(call, targeter)) return wrong(node.pos, ownOnly(call))
        return Action(call, targeter, condition, parsedDelay, map.pos)
    }

    private fun flow(
        kind: String,
        map: MapNode,
    ): Action? {
        val keys =
            when (kind) {
                "sequence" -> setOf("sequence", "if", "delay")
                "random" -> setOf("random", "if", "delay")
                "chance" -> setOf("chance", "do", "if", "delay")
                "repeat" -> setOf("repeat", "every", "do", "if", "delay")
                else -> setOf("if", "then", "else", "delay")
            }
        map.entries.forEach { (key, entry) ->
            if (key !in keys) return wrong(entry.key.pos, "unknown key \"${shorten(key)}\" of $kind")
        }
        val head = map.entries.getValue(kind).value
        val guard =
            map["if"]?.let {
                val text = (it as? ScalarNode)?.value ?: return wrong(it.pos, "a condition is a text")
                condition(text, it.pos) ?: return null
            }
        val delay = map["delay"]?.let { duration(it) ?: return null }
        var otherwise = emptyList<Action>()
        val branches =
            when (kind) {
                "sequence" -> {
                    listOf(Branch(1.0, actions(head)))
                }

                "random" -> {
                    val items = (head as? ListNode)?.items ?: return wrong(head.pos, "random is a list of choices")
                    items.map { choice(it) ?: return null }
                }

                "chance" -> {
                    val chance = chance(head) ?: return null
                    listOf(Branch(chance, body(map, "do") ?: return null), Branch(1 - chance, emptyList()))
                }

                "repeat" -> {
                    val times = (head as? ScalarNode)?.value?.toIntOrNull()
                    if (times == null || times !in 1..MAX_REPEAT) {
                        return wrong(head.pos, "repeat takes a number of times from 1 to $MAX_REPEAT")
                    }
                    val every = map["every"]?.let { duration(it) ?: return null }?.ticks ?: 0
                    val body = body(map, "do") ?: return null
                    val unrolled = List(times) { turn -> body.map { it.later(turn * every) } }.flatten()
                    listOf(Branch(1.0, unrolled))
                }

                else -> {
                    otherwise = actions(map["else"])
                    listOf(Branch(1.0, body(map, "then") ?: return null))
                }
            }
        val call = Call(kind, emptyMap(), map.pos)
        return Action(call, null, guard, delay, map.pos, branches, otherwise)
    }

    private fun body(
        map: MapNode,
        key: String,
    ): List<Action>? {
        val node = map[key]
        if (node == null) {
            missing(map.pos, key)
            return null
        }
        return actions(node)
    }

    private fun choice(node: RawNode): Branch? {
        val map = node as? MapNode
        if (map == null || "do" !in map.entries) return Branch(1.0, listOf(action(node) ?: return null))
        val weight =
            map["weight"]?.let {
                (it as? ScalarNode)?.let { text -> readNumber(text.value) }?.takeIf { number -> number >= 0 }
                    ?: return wrong(it.pos, "a weight is a number from 0")
            } ?: 1.0
        return Branch(weight, actions(map["do"]))
    }

    private fun word(
        line: ActionLine,
        start: Int,
        words: BehaviorWords,
        what: String,
    ): Pair<Call, Int>? {
        val match = line.wordAt(start)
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
                parsed
            } else {
                emptyList()
            }
        return Call(id, arguments(words, word, args, line.at(start)), line.at(start)) to end
    }

    private fun event(
        line: ActionLine,
        start: Int,
    ): Pair<Call, Int>? {
        val match = line.wordAt(start)
        if (match == null) return wrong(line.at(start), "expected an event")
        val whole = match.value
        var id = whole
        var name: ActionArgument? = null
        var word = registries.events.find(id)
        if (word == null && ':' in whole) {
            id = whole.substringBefore(':')
            word = registries.events.find(id)
            val at = line.at(start + id.length)
            name =
                ActionArgument(
                    "name",
                    ScalarNode(whole.substringAfter(':'), ScalarType.STRING, line.at(start + id.length + 1)),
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
        ) to end
    }

    private fun arguments(
        words: BehaviorWords,
        word: BehaviorWord,
        args: List<ActionArgument>,
        callAt: SourcePos,
    ): Map<String, Any> {
        if (words.reserved(word.id)) reserved(word.id, callAt)
        val result = LinkedHashMap<String, Any>()
        val handled = HashSet<String>()
        args.forEach { arg ->
            handled += arg.name
            val field = word.args.fields[arg.name]
            if (field == null) {
                diagnostics +=
                    Diagnostic(
                        DiagnosticCode.UNKNOWN_KEY,
                        "unknown argument \"${shorten(arg.name)}\"",
                        arg.keyAt,
                        closest(arg.name, word.args.fields.keys)?.let { "did you mean \"$it\"?" },
                    )
                return@forEach
            }
            val checked = value(arg.value, field.type) ?: return@forEach
            if (arg.name == "target" && (words === registries.goals || words === registries.mechanics)) {
                val name = (checked as? String)?.removePrefix("@")
                if (name != null && registries.targeters.reserved(name)) reserved("@$name", arg.value.pos)
            }
            result[arg.name] = checked
        }
        word.args.fields.forEach { (name, field) ->
            if (field.required && name !in handled) missing(callAt, name)
        }
        return result
    }

    private fun reserved(
        name: String,
        pos: SourcePos,
    ) {
        diagnostics += Diagnostic(DiagnosticCode.RESERVED_WORD, "\"$name\" is reserved and has no effect", pos)
    }

    private fun value(
        node: RawNode,
        type: WordArgType,
    ): Any? =
        when (type) {
            AnyWordArg -> {
                scalar(node)?.value
            }

            is WordsListOf -> {
                list(node)
            }

            is WordsOf -> {
                val text = scalar(node)?.value
                if (text == null) {
                    wrong(node.pos, "expected a single value")
                } else if (text !in type.options) {
                    wrong(node.pos, "expected one of ${type.options.joinToString()}, got \"${shorten(text)}\"")
                } else {
                    text
                }
            }

            is WordOf -> {
                scalarValue(node, type.type)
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

    @Suppress("CyclomaticComplexMethod")
    private fun scalarValue(
        node: RawNode,
        type: QuillValueType<*>,
    ): Any? {
        val scalar = scalar(node) ?: return wrong(node.pos, "expected a single value")
        return when (type) {
            ValueType.TEXT -> {
                scalar.value
            }

            ValueType.BOOL -> {
                scalar.value.toBooleanStrictOrNull() ?: wrong(node.pos, "expected true or false")
            }

            ValueType.INT -> {
                scalar.value.toLongOrNull() ?: wrong(node.pos, "expected a whole number")
            }

            ValueType.NUMBER -> {
                readNumber(scalar.value) ?: wrong(node.pos, "expected a number")
            }

            ValueType.DURATION -> {
                values.duration(node)
            }

            ValueType.RATE -> {
                values.rate(node)
            }

            ValueType.DENSITY -> {
                values.density(node)
            }

            ValueType.NUMBER_RANGE -> {
                values.numberRange(node)
            }

            ValueType.DURATION_RANGE -> {
                values.durationRange(node)
            }

            ValueType.DISTRIBUTION -> {
                values.distribution(node)
            }

            ValueType.CHANCE -> {
                values.chance(node)
            }

            ValueType.ID -> {
                values.providedId(node)?.let { scalar.value }
            }

            ValueType.TAG -> {
                values.tag(node)
            }

            ValueType.FORMULA -> {
                values.formula(node)?.source
            }

            else -> {
                val sink = DiagnosticSink()
                val parsed = type.parse(node, sink)
                diagnostics += sink.diagnostics
                parsed
            }
        }
    }

    private fun scalar(node: RawNode): ScalarNode? = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }

    private fun endOfDelay(
        line: ActionLine,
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

// They change the behavior that runs them, so a targeter could not move them to anybody else.
private val OWN_ONLY = setOf("goto", "cooldown", "var")

private fun movesNowhere(
    mechanic: Call,
    targeter: Call?,
): Boolean = mechanic.name in OWN_ONLY && targeter != null && targeter.name != "self"

private fun ownOnly(mechanic: Call) = "${mechanic.name} changes only the animal itself; use signal to reach others"
