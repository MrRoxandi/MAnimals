package dev.roxandi.manimals.engine.config

// What substitutions may add to one file, against parameters that multiply each other.
private const val MAX_ADDED_NODES = 100_000
private const val MAX_ADDED_CHARS = 1_000_000

private val REFERENCE = Regex("""\$\{([^{}]*)}""")
private val NAME = Regex("[A-Za-z0-9_.-]+")

private enum class Kind {
    TEXT,
    BOOL,
    NUMBER,
    DURATION,
    RATE,
    DENSITY,
    RANGE,
    CHANCE,
    ID,
    FORMULA,
    DISTRIBUTION,
    LIST,
    MAP,
}

/**
 * `${name}` in string values (R-CFG-06): parameters first, then constants of `config.yml`. A value that is only a
 * reference becomes the parameter itself, whatever its type. One instance serves one file with its templates.
 */
class ParamSubstitutor(
    // TODO(Q-33): a parameter hides a constant of the same name.
    private val constants: Map<String, RawNode>,
    private val diagnostics: MutableList<Diagnostic>,
) {
    private val params = HashMap<String, RawNode>()
    private val kinds = HashMap<String, Set<Kind>>()
    private var addedNodes = 0
    private var addedChars = 0
    private var overflow = false

    /** A `params:` block. Call from the base template to the file: the first value of a name fixes its type. */
    fun declare(block: RawNode) {
        if (block !is MapNode) {
            wrong(block.pos, "params must be a map of names to values")
            return
        }
        block.entries.forEach { (name, entry) ->
            val value = entry.value
            val expected = kinds[name].orEmpty()
            val given = kindsOf(value)
            when {
                !NAME.matches(name) -> {
                    wrong(entry.key.pos, "not a parameter name: $name")
                }

                // TODO(Q-33): a parameter that refers to another one is refused, as it is for constants.
                refers(value) -> {
                    wrong(value.pos, "the value of a parameter cannot contain \${…}")
                }

                expected.isNotEmpty() && Kind.TEXT !in expected && expected.none(given::contains) -> {
                    wrong(value.pos, "parameter $name has another type than its default")
                }

                // A text parameter takes any single value, but not nothing.
                Kind.TEXT in expected && (given.isEmpty() || value !is ScalarNode) -> {
                    wrong(value.pos, "parameter $name must be a single value")
                }

                else -> {
                    params[name] = value
                    if (expected.isEmpty()) kinds[name] = given
                }
            }
        }
    }

    fun substitute(tree: MapNode): MapNode =
        MapNode(tree.entries.mapValues { (_, entry) -> entry.copy(value = node(entry.value)) }, tree.pos)

    private fun node(node: RawNode): RawNode =
        when (node) {
            is MapNode -> substitute(node)
            is ListNode -> ListNode(node.items.map(::node), node.pos)
            is ScalarNode -> scalar(node)
        }

    private fun scalar(node: ScalarNode): RawNode {
        if (node.type != ScalarType.STRING || "\${" !in node.value) return node
        val whole = REFERENCE.matchEntire(node.value)
        return if (whole == null) interpolated(node) else value(whole.groupValues[1], node.pos) ?: node
    }

    private fun interpolated(node: ScalarNode): ScalarNode {
        var failed = false
        val text =
            REFERENCE.replace(node.value) { match ->
                val replacement = if (failed) null else textOf(match.groupValues[1], node.pos)
                if (replacement == null) failed = true
                replacement.orEmpty()
            }
        return if (failed) node else node.copy(value = text)
    }

    private fun value(
        name: String,
        at: SourcePos,
    ): RawNode? {
        val found = params[name] ?: constants[name]
        return when {
            found == null -> {
                diagnostics += Diagnostic(DiagnosticCode.UNKNOWN_PARAM, "unknown parameter \${$name}", at)
                null
            }

            !charge(found, at) -> {
                null
            }

            // Parameters are checked when declared, so this is a constant.
            name !in params && refers(found) -> {
                wrong(at, "constant \${$name} contains another \${…}")
                null
            }

            else -> {
                found
            }
        }
    }

    // TODO(Q-33): inside a longer string a list is written as `[a, b]`; maps and nested lists are refused.
    private fun textOf(
        name: String,
        at: SourcePos,
    ): String? {
        val found = value(name, at) ?: return null
        val items = (found as? ListNode)?.items ?: listOf(found)
        val scalars = items.mapNotNull { (it as? ScalarNode)?.takeUnless { item -> item.type == ScalarType.NULL } }
        val joined = scalars.joinToString { it.value }
        return when {
            scalars.size != items.size -> {
                wrong(at, "\${$name} cannot be part of a string")
                null
            }

            found is ListNode -> {
                "[$joined]"
            }

            else -> {
                joined
            }
        }
    }

    /** Counts what a substitution adds; stops walking as soon as the limit is passed. */
    private fun charge(
        node: RawNode,
        at: SourcePos,
    ): Boolean {
        if (!overflow) {
            addedNodes++
            if (node is ScalarNode) addedChars += node.value.length
            overflow = addedNodes > MAX_ADDED_NODES || addedChars > MAX_ADDED_CHARS
            if (overflow) wrong(at, "parameters expand to too much text")
        }
        return !overflow && children(node).all { charge(it, at) }
    }

    private fun wrong(
        at: SourcePos,
        message: String,
    ) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, at)
    }
}

private fun children(node: RawNode): List<RawNode> =
    when (node) {
        is ScalarNode -> emptyList()
        is ListNode -> node.items
        is MapNode -> node.entries.values.map { it.value }
    }

private fun refers(node: RawNode): Boolean =
    if (node is ScalarNode) REFERENCE.containsMatchIn(node.value) else children(node).any(::refers)

/** The types a value can be read as; empty for `~`. */
private fun kindsOf(node: RawNode): Set<Kind> =
    when {
        node is ListNode -> setOf(Kind.LIST)
        node is MapNode -> setOf(Kind.MAP)
        (node as ScalarNode).type == ScalarType.NULL -> emptySet()
        node.type == ScalarType.BOOL -> setOf(Kind.BOOL)
        else -> readableAs(node)
    }

private fun readableAs(scalar: ScalarNode): Set<Kind> {
    val read = ValueParser(mutableListOf())
    val found =
        listOfNotNull(
            Kind.NUMBER.takeIf { scalar.type == ScalarType.INT || scalar.type == ScalarType.FLOAT },
            read.duration(scalar)?.let { Kind.DURATION },
            read.rate(scalar)?.let { Kind.RATE },
            read.density(scalar)?.let { Kind.DENSITY },
            (read.numberRange(scalar) ?: read.durationRange(scalar))?.let { Kind.RANGE },
            read.chance(scalar)?.let { Kind.CHANCE },
            read.providedId(scalar)?.let { Kind.ID },
            read.formula(scalar)?.let { Kind.FORMULA },
            read.distribution(scalar)?.let { Kind.DISTRIBUTION },
        )
    return found.toSet().ifEmpty { setOf(Kind.TEXT) }
}
