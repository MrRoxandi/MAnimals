package dev.roxandi.manimals.engine.config

import java.util.IdentityHashMap
import kotlin.math.abs

private const val MAX_DISTANCE = 2

// Says which format the file has, so no section declares it (R-CFG-13).
private const val VERSION_KEY = "config-version"

/**
 * Checks a merged tree against the schema of [registry]: R-CFG-10 and R-CFG-11. One instance serves one file.
 */
class SchemaValidator(
    private val registry: SchemaRegistry,
    private val diagnostics: MutableList<Diagnostic>,
) {
    private val values = ValueParser(diagnostics)

    // Aliases repeat one node, maybe a very long one, many times: each is checked and reported once.
    private val scalars = IdentityHashMap<ScalarNode, MutableMap<SchemaType, RawNode?>>()

    /** [root] without the rules that need a plugin which is not installed; the rest is kept, even if wrong. */
    fun validate(root: MapNode): MapNode {
        val version = root.entries[VERSION_KEY]
        val checked = section(MapNode(root.entries - VERSION_KEY, root.pos), registry.root).first
        val entries = if (version == null) checked.entries else mapOf(VERSION_KEY to version) + checked.entries
        return MapNode(entries, root.pos)
    }

    /** Null when the node is a rule that is off for lack of a plugin. */
    private fun check(
        node: RawNode,
        type: SchemaType,
    ): RawNode? {
        if (node !is ScalarNode) return checkNew(node, type)
        val checked = scalars.getOrPut(node) { HashMap() }
        if (type !in checked) checked[type] = checkNew(node, type)
        return checked[type]
    }

    private fun checkNew(
        node: RawNode,
        type: SchemaType,
    ): RawNode? =
        when (type) {
            AnyType -> {
                node
            }

            is ValueType -> {
                value(node, type)
            }

            is ChoiceType -> {
                choice(node, type)
            }

            is ListType -> {
                if (node is ListNode) {
                    ListNode(node.items.mapNotNull { check(it, type.item) }, node.pos)
                } else {
                    diagnostics.wrong(node, type)
                }
            }

            is MapType -> {
                if (node is MapNode) entries(node, type) else diagnostics.wrong(node, type)
            }

            is SectionType -> {
                if (node is MapNode) {
                    val (checked, off) = section(node, type)
                    checked.takeUnless { off }
                } else {
                    diagnostics.wrong(node, type)
                }
            }

            is AnyOfType -> {
                union(node, type)
            }
        }

    private fun value(
        node: RawNode,
        type: ValueType,
    ): RawNode? =
        when (type) {
            ValueType.ID -> {
                providedId(node)
            }

            ValueType.TEXT, ValueType.BOOL, ValueType.INT, ValueType.NUMBER -> {
                if (isPlain(node, type)) node else diagnostics.wrong(node, type)
            }

            else -> {
                node.also { parse(it, type) }
            }
        }

    // The parser reports the wrong value itself.
    private fun parse(
        node: RawNode,
        type: ValueType,
    ) {
        when (type) {
            ValueType.DURATION -> values.duration(node)
            ValueType.RATE -> values.rate(node)
            ValueType.DENSITY -> values.density(node)
            ValueType.NUMBER_RANGE -> values.numberRange(node)
            ValueType.DURATION_RANGE -> values.durationRange(node)
            ValueType.DISTRIBUTION -> values.distribution(node)
            ValueType.CHANCE -> values.chance(node)
            ValueType.TAG -> values.tag(node)
            ValueType.FORMULA -> values.formula(node)
            ValueType.TEXT, ValueType.BOOL, ValueType.INT, ValueType.NUMBER, ValueType.ID -> error("not parsed: $type")
        }
    }

    private fun providedId(node: RawNode): RawNode? {
        val id = values.providedId(node) ?: return node
        val plugin = registry.pluginOf(id.provider)
        return when {
            !registry.knows(id.provider) -> {
                // TODO(Q-37): refused until the owner says what a provider nobody registered means.
                val message = "there is no provider \"${shorten(id.provider)}\""
                val hint = hint(id.provider, registry.providerNames())
                diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos, hint)
                node
            }

            registry.missing(plugin) -> {
                diagnostics.needsPlugin((node as ScalarNode).value, plugin, node.pos)
            }

            else -> {
                node
            }
        }
    }

    private fun choice(
        node: RawNode,
        type: ChoiceType,
    ): RawNode {
        val text = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL }?.value
        if (text !in type.options) diagnostics.wrong(node, type, text?.let { hint(it, type.options) })
        return node
    }

    private fun entries(
        node: MapNode,
        type: MapType,
    ): MapNode {
        val entries = LinkedHashMap<String, MapEntry>()
        node.entries.forEach { (name, entry) ->
            val key = check(entry.key, type.key)
            val value = check(entry.value, type.value)
            if (key != null && value != null) entries[name] = MapEntry(entry.key, value)
        }
        return MapNode(entries, node.pos)
    }

    // TODO(Q-36): the owner has not said what exactly "the rule is switched off" covers.

    /**
     * The section without the keys that are off, and whether a required one is among them: then the whole section
     * is a rule that cannot work.
     */
    private fun section(
        node: MapNode,
        type: SectionType,
    ): Pair<MapNode, Boolean> {
        val entries = LinkedHashMap<String, MapEntry>()
        var off = false
        node.entries.forEach { (name, entry) ->
            val field = type.fields[name]
            val value =
                when {
                    field == null -> {
                        val message = "unknown key \"${shorten(name)}\""
                        val hint = hint(name, type.fields.keys)
                        diagnostics += Diagnostic(DiagnosticCode.UNKNOWN_KEY, message, entry.key.pos, hint)
                        entry.value
                    }

                    registry.missing(field.plugin) -> {
                        diagnostics.needsPlugin(name, field.plugin, entry.key.pos)
                    }

                    else -> {
                        check(entry.value, field.type).also { if (it == null && field.required) off = true }
                    }
                }
            if (value != null) entries[name] = MapEntry(entry.key, value)
        }
        type.fields
            .filter { (name, field) -> field.required && name !in node.entries && !registry.missing(field.plugin) }
            .forEach { (name, _) ->
                diagnostics += Diagnostic(DiagnosticCode.MISSING_KEY, "missing key \"$name\"", node.pos)
            }
        return MapNode(entries, node.pos) to off
    }

    private fun union(
        node: RawNode,
        type: AnyOfType,
    ): RawNode? {
        val fitting = type.options.filter { fits(node, it) }
        // The only option of this shape explains its own mistakes best.
        val only = fitting.singleOrNull()
        if (only != null) return check(node, only)
        val match =
            fitting
                .asSequence()
                .map { option ->
                    val found = ArrayList<Diagnostic>()
                    SchemaValidator(registry, found).check(node, option) to found
                }.firstOrNull { (_, found) -> found.none { it.severity == Severity.ERROR } }
        if (match != null) diagnostics += match.second
        return if (match != null) match.first else diagnostics.wrong(node, type)
    }
}

private fun isPlain(
    node: RawNode,
    type: ValueType,
): Boolean {
    val scalar = (node as? ScalarNode)?.takeIf { it.type != ScalarType.NULL } ?: return false
    return when (type) {
        ValueType.BOOL -> {
            scalar.type == ScalarType.BOOL
        }

        ValueType.INT -> {
            scalar.type == ScalarType.INT && scalar.value.toLongOrNull() != null
        }

        ValueType.NUMBER -> {
            (scalar.type == ScalarType.INT || scalar.type == ScalarType.FLOAT) &&
                readNumber(scalar.value) != null
        }

        else -> {
            true
        }
    }
}

// Returns the node, so that a wrong value stays in the tree: its error already stops the reload.
private fun MutableList<Diagnostic>.wrong(
    node: RawNode,
    type: SchemaType,
    hint: String? = null,
): RawNode {
    val message = "expected ${expected(type)}, got ${describe(node)}"
    this += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos, hint)
    return node
}

private fun MutableList<Diagnostic>.needsPlugin(
    word: String,
    plugin: String?,
    pos: SourcePos,
): Nothing? {
    this += Diagnostic(DiagnosticCode.MISSING_PLUGIN, "\"${shorten(word)}\" needs the plugin $plugin", pos)
    return null
}

private fun fits(
    node: RawNode,
    type: SchemaType,
): Boolean =
    when (type) {
        AnyType -> true
        is ValueType, is ChoiceType -> node is ScalarNode
        is ListType -> node is ListNode
        is MapType, is SectionType -> node is MapNode
        is AnyOfType -> type.options.any { fits(node, it) }
    }

private fun expected(type: SchemaType): String =
    when (type) {
        AnyType -> "anything"
        is ValueType -> type.expected
        is ChoiceType -> "one of ${type.options.joinToString()}"
        is ListType -> "a list"
        is MapType, is SectionType -> "a map"
        is AnyOfType -> type.options.joinToString(" or ") { expected(it) }
    }

private fun hint(
    word: String,
    known: Collection<String>,
) = closest(word, known)?.let { "did you mean \"$it\"?" }

/** The known word at a Levenshtein distance of at most two from [word], the closest one (R-CFG-10). */
internal fun closest(
    word: String,
    known: Collection<String>,
): String? =
    known
        // Also keeps a huge word from a config cheap.
        .filter { abs(it.length - word.length) <= MAX_DISTANCE }
        .map { it to distance(word, it) }
        .filter { it.second <= MAX_DISTANCE }
        .minByOrNull { it.second }
        ?.first

private fun distance(
    from: String,
    to: String,
): Int {
    var row = IntArray(to.length + 1) { it }
    from.forEachIndexed { i, a ->
        val next = IntArray(to.length + 1)
        next[0] = i + 1
        to.forEachIndexed { j, b ->
            next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a == b) 0 else 1)
        }
        row = next
    }
    return row[to.length]
}
