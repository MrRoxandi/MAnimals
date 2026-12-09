package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.ScalarType
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.closest
import dev.roxandi.manimals.engine.config.readNumber
import dev.roxandi.manimals.engine.config.shorten

// Together they bound the work and the stack of one evaluation.
private const val MAX_DEPTH = 32
private const val MAX_OPERATIONS = 512

// A shorter unknown name followed by `=` is taken for an assignment, not for a typo.
private const val MIN_TYPO = 3

private val COMPARISONS =
    mapOf(
        "=" to "==",
        "==" to "==",
        "eq" to "==",
        "!=" to "!=",
        "ne" to "!=",
        "<" to "<",
        "lt" to "<",
        "<=" to "<=",
        "le" to "<=",
        ">" to ">",
        "gt" to ">",
        ">=" to ">=",
        "ge" to ">=",
        "=~" to "=~",
        "!~" to "!~",
        "in" to "in",
    )
private val NUMERIC = setOf(ExprType.NUMBER, ExprType.ANY)
private val LOGICAL = setOf(ExprType.BOOL, ExprType.ANY)

/** [text] is the JEXL of R-EXP-01, [code] is what is really run: every word goes through [AnimalView]. */
private data class Term(
    val type: ExprType,
    val text: String,
    val code: String = text,
) {
    fun number(): String {
        if (type !in NUMERIC) wrong("expected a number, got $text")
        return if (type == ExprType.ANY) "_.num($code)" else code
    }

    fun flag(): String {
        if (type !in LOGICAL) wrong("expected true or false, got $text")
        return if (type == ExprType.ANY) "_.bool($code)" else code
    }
}

internal class Translation(
    val text: String,
    val code: String,
    val calls: List<FunctionSignature>,
    /** The plugin of a word that is used while the plugin is absent. */
    val missingPlugin: String?,
)

// Only this part of JEXL is accepted; syntax and type errors are MA-CFG-021.

/**
 * The short syntax of R-EXP-01 into JEXL, with the names and types checked (R-EXP-04). This grammar is the first
 * line of the sandbox: JEXL only ever sees text built here, out of operators, literals and registered words.
 */
internal class ShortSyntaxTranslator(
    private val registry: FunctionRegistry,
    private val curves: Set<String>,
) {
    fun translate(
        source: String,
        expected: ExprType,
    ): Translation {
        val parser = Parser(registry, curves, tokenize(source))
        val term = parser.whole()
        val code = if (expected == ExprType.BOOL) term.flag() else term.number()
        return Translation(term.text, code, parser.calls, parser.missingPlugin)
    }
}

// One function per rule of the grammar. The precedence is that of JEXL, so the parts are simply joined.
@Suppress("TooManyFunctions")
private class Parser(
    private val registry: FunctionRegistry,
    private val curves: Set<String>,
    private val tokens: List<Token>,
) {
    val calls = ArrayList<FunctionSignature>()
    var missingPlugin: String? = null
    private var at = 0
    private var depth = 0
    private var operations = 0

    private val next get() = tokens[at]

    // A quoted "and" is a text, not an operator.
    private val operator get() =
        next.text.takeIf { next.kind == TokenKind.OPERATOR || next.kind == TokenKind.WORD }

    fun whole(): Term {
        val term = expression()
        if (next.kind != TokenKind.END) unexpected()
        return term
    }

    private fun expression(): Term {
        val condition = or()
        if (!accept("?")) return condition
        return nested {
            operation()
            val yes = expression()
            expect(":")
            val no = expression()
            if (yes.type != no.type) wrong("both sides of ?: must be of one type")
            val text = "${condition.text} ? ${yes.text} : ${no.text}"
            Term(yes.type, text, "${condition.flag()} ? ${yes.code} : ${no.code}")
        }
    }

    private fun or() = logical("||", setOf("|", "||", "or"), ::and)

    private fun and() = logical("&&", setOf("&", "&&", "and"), ::comparison)

    private fun logical(
        jexl: String,
        spellings: Set<String>,
        operand: () -> Term,
    ): Term {
        var left = operand()
        while (operator in spellings) {
            skipOperator()
            val right = operand()
            val code = "${left.flag()} $jexl ${right.flag()}"
            left = Term(ExprType.BOOL, "${left.text} $jexl ${right.text}", code)
        }
        return left
    }

    private fun comparison(): Term {
        val left = additive()
        val jexl = COMPARISONS[operator] ?: return left
        skipOperator()
        val result =
            when (jexl) {
                "in" -> {
                    if (next.text == "[") member(left, "=~") else between(left)
                }

                "=~", "!~" -> {
                    // Anything but a list would be a regular expression, which can hang the server.
                    if (next.text != "[") forbidden("a regular expression")
                    member(left, jexl)
                }

                "==", "!=" -> {
                    equality(left, jexl)
                }

                else -> {
                    val number = left.number()
                    val right = additive()
                    val code = "$number $jexl ${right.number()}"
                    Term(ExprType.BOOL, "${left.text} $jexl ${right.text}", code)
                }
            }
        if (operator in COMPARISONS) wrong("comparisons cannot be chained, join them with &")
        return result
    }

    private fun equality(
        left: Term,
        jexl: String,
    ): Term {
        val right = if (isBareValue(left.type)) textValue(take().text) else additive()
        val sameType = left.type == right.type && left.type != ExprType.TAG
        if (!sameType && left.type != ExprType.ANY && right.type != ExprType.ANY) {
            wrong("cannot compare ${left.text} with ${right.text}")
        }
        val text = "${left.text} $jexl ${right.text}"
        return Term(ExprType.BOOL, text, "${left.code} $jexl ${right.code}")
    }

    // `mood=panic`: a bare word to the right of a text is that text, unless it is a word that gives a text too.
    private fun isBareValue(left: ExprType): Boolean {
        if (next.kind != TokenKind.WORD || next.text in RESERVED || tokens[at + 1].text == "(") return false
        val word = registry.find(next.text)?.takeIf { it.args.isEmpty() }
        return when (left) {
            ExprType.TEXT -> word?.result != ExprType.TEXT
            ExprType.ANY -> word == null
            else -> false
        }
    }

    // `x in 0.2..0.5`. The code evaluates x once, so `random()` is drawn once.
    private fun between(left: Term): Term {
        // Checked first: `block_below in grass_block` is a missing list, not an unknown word.
        val value = left.number()
        val from = additive()
        expect("..")
        val to = additive()
        val text = "(${left.text} >= ${from.text} && ${left.text} <= ${to.text})"
        return Term(ExprType.BOOL, text, "_.between($value, ${from.number()}, ${to.number()})")
    }

    private fun member(
        left: Term,
        jexl: String,
    ): Term {
        val items = list()
        val types = items.map { it.type }.toSet()
        val fits =
            when (left.type) {
                ExprType.TEXT, ExprType.NUMBER -> types.all { it == left.type }
                ExprType.ANY -> types.size <= 1
                else -> false
            }
        if (!fits) wrong("the list does not match ${left.text}")
        val text = "${left.text} $jexl [${items.joinToString { it.text }}]"
        return Term(ExprType.BOOL, text, "${left.code} $jexl [${items.joinToString { it.code }}]")
    }

    private fun list(): List<Term> {
        expect("[")
        val items = ArrayList<Term>()
        while (!accept("]")) {
            if (items.isNotEmpty()) expect(",")
            items +=
                when {
                    next.kind == TokenKind.NUMBER -> number(take().text)
                    isName() && next.text !in RESERVED -> textValue(take().text)
                    else -> wrong("a list holds names or numbers, got ${shorten(next.text)}")
                }
        }
        return items
    }

    private fun additive() = arithmetic(setOf("+", "-"), ::multiplicative)

    private fun multiplicative() = arithmetic(setOf("*", "/", "%"), ::unary)

    private fun arithmetic(
        operators: Set<String>,
        operand: () -> Term,
    ): Term {
        var left = operand()
        while (operator in operators) {
            val jexl = next.text
            skipOperator()
            val right = operand()
            val code = "${left.number()} $jexl ${right.number()}"
            left = Term(ExprType.NUMBER, "${left.text} $jexl ${right.text}", code)
        }
        return left
    }

    private fun unary(): Term =
        when (operator) {
            "!", "not" -> {
                skipOperator()
                nested {
                    val term = unary()
                    Term(ExprType.BOOL, "!${term.text}", "!${term.flag()}")
                }
            }

            "-" -> {
                skipOperator()
                nested {
                    val term = unary()
                    // Two minuses side by side would be a decrement.
                    val text = if (term.text.startsWith('-')) "-(${term.text})" else "-${term.text}"
                    Term(ExprType.NUMBER, text, "-(${term.number()})")
                }
            }

            else -> {
                primary()
            }
        }

    private fun primary(): Term =
        when (next.kind) {
            TokenKind.NUMBER -> {
                number(take().text)
            }

            TokenKind.STRING -> {
                textValue(take().text)
            }

            TokenKind.TAG -> {
                tag(take().text)
            }

            TokenKind.WORD -> {
                word()
            }

            else -> {
                if (!accept("(")) unexpected()
                nested {
                    val inner = expression()
                    expect(")")
                    Term(inner.type, "(${inner.text})", "(${inner.code})")
                }
            }
        }

    private fun number(source: String): Term {
        readNumber(source)?.let { return Term(ExprType.NUMBER, source, "${it}d") }
        // A duration is its number of ticks.
        val node = ScalarNode(source, ScalarType.STRING, SourcePos("", 1, 1))
        val ticks = ValueParser(mutableListOf()).duration(node) ?: wrong("not a number or a duration: $source")
        return Term(ExprType.NUMBER, ticks.value.toString(), "${ticks.value.toDouble()}d")
    }

    // How ids and states are compared.
    // Ids of the game are compared without the `minecraft:` namespace, see ConditionContext.
    private fun textValue(value: String) = quoted(value.removePrefix("minecraft:"))

    private fun quoted(value: String) = Term(ExprType.TEXT, "'${value.replace("'", "\\'")}'")

    private fun tag(name: String) = Term(ExprType.TAG, "tag('$name')", "'#$name'")

    private fun word(): Term {
        val name = take().text
        return if (name == "true" || name == "false") Term(ExprType.BOOL, name) else call(name)
    }

    private fun call(name: String): Term {
        val call = next.text == "("
        if (call && ':' in name) forbidden("$name(")
        val signature = registry.find(name) ?: unknownWord(name)
        operation()
        if (registry.missing(signature.plugin)) missingPlugin = signature.plugin
        val args = if (call) arguments(signature) else emptyList()
        if (args.size != signature.args.size) wrongArity(signature)
        val text = if (call) "$name(${args.joinToString { it.text }})" else name
        // `tag('x')` written out is the same as `#x`.
        return if (signature.result == ExprType.TAG) {
            tag(args.single().text.removeSurrounding("'"))
        } else {
            calls += signature
            val code = listOf("${calls.lastIndex}") + args.map { it.code }
            Term(signature.result, text, "_.call(${code.joinToString()})")
        }
    }

    private fun unknownWord(name: String): Nothing {
        val similar = closest(name, registry.words)
        if (next.text == "=" && (similar == null || name.length < MIN_TYPO)) forbidden("assignment to $name")
        val hint = similar?.let { "did you mean \"$it\"?" }
        throw ExprException(DiagnosticCode.UNKNOWN_NAME, "unknown function or value ${shorten(name)}", hint)
    }

    private fun arguments(signature: FunctionSignature): List<Term> =
        nested {
            expect("(")
            val args = ArrayList<Term>()
            while (!accept(")")) {
                if (args.isNotEmpty()) expect(",")
                val type = signature.args.getOrNull(args.size) ?: wrongArity(signature)
                args += argument(signature.name, type)
            }
            args
        }

    @Suppress("CyclomaticComplexMethod")
    private fun argument(
        function: String,
        type: ArgType,
    ): Term =
        when (type) {
            ArgType.Number -> {
                val term = expression()
                Term(ExprType.NUMBER, term.text, term.number())
            }

            ArgType.Text -> {
                if (next.kind != TokenKind.STRING) badArgument("$function takes a quoted text")
                quoted(take().text)
            }

            is ArgType.Name -> {
                name(function, type.kind)
            }

            ArgType.Target -> {
                when {
                    next.kind == TokenKind.TAG -> tag(take().text)
                    next.text == "tag" && tokens[at + 1].text == "(" -> word()
                    isName() -> textValue(take().text)
                    else -> badArgument("$function takes #tag or a species")
                }
            }

            ArgType.Item -> {
                when {
                    next.kind == TokenKind.TAG -> tag(take().text)

                    next.text == "tag" && tokens[at + 1].text == "(" -> word()

                    // Kept whole: `minecraft:apple` and `craftengine:farm:egg` are references of a provider.
                    isName() -> quoted(take().text)

                    else -> badArgument("$function takes #tag or an item")
                }
            }
        }

    private fun name(
        function: String,
        kind: String,
    ): Term {
        if (!isName()) badArgument("$function takes a name")
        val name = take().text
        // Curves are content, not words of a module: they come with the compiler.
        val known = if (kind == "curve") curves else registry.vocabularyOf(kind)
        if (known != null && name !in known) {
            val hint = closest(name, known)?.let { "did you mean \"$it\"?" }
            badArgument("there is no $kind ${shorten(name)}", hint)
        }
        return quoted(name)
    }

    private fun isName() = next.kind == TokenKind.WORD || next.kind == TokenKind.STRING

    private fun wrongArity(signature: FunctionSignature): Nothing =
        badArgument("${signature.name} takes ${signature.args.size} argument(s)")

    private fun badArgument(
        message: String,
        hint: String? = null,
    ): Nothing = throw ExprException(DiagnosticCode.UNKNOWN_ARGUMENT, message, hint)

    private fun <T> nested(read: () -> T): T {
        if (++depth > MAX_DEPTH) forbidden("nesting deeper than $MAX_DEPTH")
        return read().also { depth-- }
    }

    private fun operation() {
        if (++operations > MAX_OPERATIONS) forbidden("more than $MAX_OPERATIONS operators and words")
    }

    private fun skipOperator() {
        operation()
        at++
    }

    private fun take(): Token {
        val token = next
        if (token.kind == TokenKind.END) wrong("the expression is not finished")
        at++
        return token
    }

    private fun accept(symbol: String): Boolean {
        val found = next.kind == TokenKind.OPERATOR && next.text == symbol
        if (found) at++
        return found
    }

    private fun expect(symbol: String) {
        if (!accept(symbol)) wrong("expected $symbol, got ${shorten(next.text)}")
    }

    private fun unexpected(): Nothing {
        // `x[0]` reads from an object.
        if (next.text == "[") forbidden("[")
        wrong("unexpected ${shorten(next.text)}")
    }
}
