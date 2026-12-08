package dev.roxandi.manimals.engine.config

import java.math.BigDecimal

private const val OPERATORS = "+-!"
private const val RENDER = "render"
private val FACTOR = Regex("""\*(\d{1,19}(?:\.\d{1,19})?)""")

/**
 * Merges one tree over another by R-CFG-07. Maps merge deeply, lists and scalars replace; the key suffixes
 * `+ - !`, `~` and `"*1.5"` change that. Every value keeps the position of the layer that set it last.
 * In the `render` section of a [cosmetic] `~` is a value that forbids wearing (R-COS-04), so it stays.
 */
class Merger(
    private val diagnostics: MutableList<Diagnostic>,
    private val cosmetic: Boolean = false,
) {
    fun merge(
        base: MapNode,
        over: MapNode,
    ): MapNode = merge(base, over, keepNulls = false, nullsUnder = RENDER.takeIf { cosmetic })

    /** A realism preset: each `"*1.5"` multiplies what [base] has; keys that [base] lacks are not added. */
    fun scale(
        base: MapNode,
        preset: MapNode,
    ): MapNode {
        val entries = LinkedHashMap(base.entries)
        preset.entries.forEach { (key, entry) ->
            val old = entries[key]
            val value = entry.value
            val result =
                when {
                    value is MapNode && key.last() !in OPERATORS -> {
                        val under = old?.value as? MapNode
                        scale(under ?: MapNode(emptyMap(), value.pos), value).takeIf { under != null }
                    }

                    key.last() in OPERATORS || factorOf(value) == null -> {
                        wrong(value, "a preset only multiplies, such as \"*1.5\"")
                    }

                    else -> {
                        old?.let { multiplied(it.value, value) }
                    }
                }
            if (old != null && result != null) entries[key] = old.copy(value = result)
        }
        return MapNode(entries, base.pos)
    }

    private fun merge(
        base: MapNode,
        over: MapNode,
        keepNulls: Boolean,
        nullsUnder: String?,
    ): MapNode {
        val entries = LinkedHashMap(base.entries)
        over.entries.values.forEach { apply(entries, it, keepNulls, nullsUnder) }
        return MapNode(entries, over.pos)
    }

    private fun apply(
        entries: LinkedHashMap<String, MapEntry>,
        entry: MapEntry,
        keepNulls: Boolean,
        nullsUnder: String?,
    ) {
        val written = entry.key.value
        val operator = written.last().takeIf { written.length > 1 && it in OPERATORS }
        val key = if (operator == null) written else written.dropLast(1)
        val keeps = keepNulls || key == nullsUnder
        val value = entry.value
        val old = entries[key]?.value?.takeUnless(::isNull)
        val result =
            when {
                operator == '+' || operator == '-' -> {
                    changeList(old, value, operator)
                }

                isNull(value) -> {
                    if (!keeps) entries.remove(key)
                    value.takeIf { keeps }
                }

                value is MapNode -> {
                    val under = (old as? MapNode).takeIf { operator != '!' }
                    merge(under ?: MapNode(emptyMap(), value.pos), value, keeps, nullsUnder = null)
                }

                else -> {
                    multiplied(old.takeIf { operator != '!' }, value)
                }
            }
        if (result != null) entries[key] = MapEntry(ScalarNode(key, ScalarType.STRING, entry.key.pos), result)
    }

    private fun changeList(
        old: RawNode?,
        value: RawNode,
        operator: Char,
    ): RawNode? {
        if (value !is ListNode || (old != null && old !is ListNode)) {
            return wrong(value, "\"$operator\" works on a list with a list")
        }
        val inherited = old?.items
        return when {
            operator == '+' -> {
                ListNode(inherited.orEmpty() + value.items, value.pos)
            }

            inherited == null -> {
                null
            }

            else -> {
                // A set: both lists come from users and may be long.
                val removed = value.items.mapTo(HashSet(), ::content)
                ListNode(inherited.filterNot { content(it) in removed }, value.pos)
            }
        }
    }

    /** [value] itself, or the inherited value multiplied when it is `*1.5`. */
    private fun multiplied(
        old: RawNode?,
        value: RawNode,
    ): RawNode? {
        val factor = factorOf(value) ?: return value
        val result = (old as? ScalarNode)?.let { multiply(it, factor, (value as ScalarNode).pos) }
        return result ?: wrong(
            value,
            "cannot apply ${(value as ScalarNode).value}: it needs an inherited number, speed, density, duration, " +
                "range or percent, and gives whole ticks and at most 100%",
        )
    }

    private fun wrong(
        value: RawNode,
        message: String,
    ): Nothing? {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, value.pos)
        return null
    }
}

private fun factorOf(node: RawNode): BigDecimal? =
    (node as? ScalarNode)
        ?.let { FACTOR.matchEntire(it.value) }
        ?.groupValues
        ?.get(1)
        ?.toBigDecimal()

private fun isNull(node: RawNode) = node is ScalarNode && node.type == ScalarType.NULL

/** The value without positions. */
private fun content(node: RawNode): Any? =
    when (node) {
        is ScalarNode -> node.value.takeUnless { node.type == ScalarType.NULL }
        is ListNode -> node.items.map(::content)
        is MapNode -> node.entries.mapValues { content(it.value.value) }
    }
