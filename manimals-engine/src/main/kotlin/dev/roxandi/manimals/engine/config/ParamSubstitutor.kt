package dev.roxandi.manimals.engine.config

// What substitutions may add to one file, against parameters that multiply each other.
private const val MAX_ADDED_NODES = 100_000
private const val MAX_ADDED_CHARS = 1_000_000

private val REFERENCE = Regex("""\$\{([^{}]*)}""")
private val NAME = Regex("[A-Za-z0-9_.-]+")

// The section of a species that has its own parameters: the behavior compiler substitutes it with the parameters of
// the behavior templates as well, so a name that only a behavior template declares is its business, not an error here.
private val DEFERRED = setOf("behavior")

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
@Suppress("TooManyFunctions")
class ParamSubstitutor(
    // A parameter hides a constant of the same name.
    private val constants: Map<String, RawNode>,
    private val diagnostics: MutableList<Diagnostic>,
) {
    private val params = HashMap<String, RawNode>()
    private val kinds = HashMap<String, Set<Kind>>()

    // Names that a child declares first, and every name referred to: together they show misspellings.
    private val introduced = LinkedHashMap<String, SourcePos>()
    private val used = HashSet<String>()
    private var addedNodes = 0
    private var addedChars = 0
    private var overflow = false

    /**
     * A `params:` block. Call from the base template to the file: the first value of a name fixes its type.
     * [child] tells that the block belongs to a file that extends or patches another.
     */
    fun declare(
        block: RawNode,
        child: Boolean = false,
    ) {
        if (block !is MapNode) {
            wrong(block.pos, "params must be a map of names to values")
            return
        }
        block.entries.values.forEach { declare(it, child) }
    }

    /** Values another file has declared already, under the same type rules. Nothing warns if they stay unused. */
    fun inherit(values: Map<String, RawNode>) {
        values.forEach { (name, value) ->
            declare(MapEntry(ScalarNode(name, ScalarType.STRING, value.pos), value), child = false)
        }
    }

    private fun declare(
        entry: MapEntry,
        child: Boolean,
    ) {
        val name = entry.key.value
        val value = entry.value
        val expected = kinds[name].orEmpty()
        val given = kindsOf(value)
        when {
            !NAME.matches(name) -> {
                wrong(entry.key.pos, "not a parameter name: $name")
            }

            // A parameter that refers to another one is refused, as it is for constants.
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
                if (child && name !in params) introduced[name] = entry.key.pos
                params[name] = value
                if (expected.isEmpty()) kinds[name] = given
            }
        }
    }

    /**
     * Warnings for the names a child added that nothing refers to: most likely a misspelled parameter of a
     * template. Call after all layers are substituted.
     */
    fun warnUnused() {
        introduced.filterKeys { it !in used }.forEach { (name, pos) ->
            val message = "parameter $name is not declared by a template and is never used"
            diagnostics += Diagnostic(DiagnosticCode.UNUSED_PARAM, message, pos, "check the spelling")
        }
    }

    fun substitute(tree: MapNode): MapNode =
        MapNode(
            tree.entries.mapValues { (name, entry) ->
                if (name in DEFERRED) {
                    references(entry.value)
                    entry
                } else {
                    entry.copy(value = node(entry.value))
                }
            },
            tree.pos,
        )

    /** The parameters as they were declared, for whoever compiles a [DEFERRED] section. */
    fun values(): Map<String, RawNode> = params.toMap()

    // The deferred section still uses the parameters of this file, so they must not look unused.
    private fun references(node: RawNode) {
        when (node) {
            is ScalarNode -> {
                if (node.type == ScalarType.STRING) REFERENCE.findAll(node.value).forEach { used += it.groupValues[1] }
            }

            is ListNode -> {
                node.items.forEach(::references)
            }

            is MapNode -> {
                node.entries.values.forEach { references(it.value) }
            }
        }
    }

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
        used += name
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

    // Inside a longer string a list is written as `[a, b]`; maps and nested lists are refused.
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
