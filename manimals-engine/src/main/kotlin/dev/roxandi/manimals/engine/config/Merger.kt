package dev.roxandi.manimals.engine.config

import java.math.BigDecimal

private const val OPERATORS = "+-!"
private val FACTOR = Regex("""\*(\d{1,19}(?:\.\d{1,19})?)""")

/**
 * Merges one tree over another by R-CFG-07. Maps merge deeply, lists and scalars replace; the key suffixes
 * `+ - !`, `~` and `"*1.5"` change that. Every value keeps the position of the layer that set it last.
 */
class Merger(
    private val diagnostics: MutableList<Diagnostic>,
) {
    fun merge(
        base: MapNode,
        over: MapNode,
    ): MapNode {
        val entries = LinkedHashMap(base.entries)
        over.entries.values.forEach { apply(entries, it) }
        return MapNode(entries, over.pos)
    }

    private fun apply(
        entries: LinkedHashMap<String, MapEntry>,
        entry: MapEntry,
    ) {
        val written = entry.key.value
        val operator = written.last().takeIf { written.length > 1 && it in OPERATORS }
        val key = if (operator == null) written else written.dropLast(1)
        val value = entry.value
        val old = entries[key]?.value?.takeUnless(::isNull)
        val result =
            when {
                operator == '+' || operator == '-' -> {
                    changeList(old, value, operator)
                }

                isNull(value) -> {
                    // TODO(Q-30): `~` with nothing to delete stays: in cosmetics it forbids wearing.
                    if (old != null) entries.remove(key)
                    value.takeIf { old == null }
                }

                value is MapNode -> {
                    val under = (old as? MapNode).takeIf { operator != '!' }
                    merge(under ?: MapNode(emptyMap(), value.pos), value)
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

    /** [value] itself, or the inherited number or speed multiplied when it is `*1.5`. */
    private fun multiplied(
        old: RawNode?,
        value: RawNode,
    ): RawNode? {
        val factor = (value as? ScalarNode)?.let { FACTOR.matchEntire(it.value) } ?: return value
        val result = (old as? ScalarNode)?.let { times(it, factor.groupValues[1].toDouble(), value.pos) }
        return result ?: wrong(value, "${value.value} needs an inherited number or speed")
    }

    // TODO(Q-31): only numbers and speeds are multiplied; durations and ranges are refused.
    private fun times(
        inherited: ScalarNode,
        factor: Double,
        pos: SourcePos,
    ): ScalarNode? {
        val isSpeed = ValueParser(mutableListOf()).rate(inherited) != null
        val isNumber = inherited.type == ScalarType.INT || inherited.type == ScalarType.FLOAT
        val number = if (isSpeed) inherited.value.substringBefore('/') else inherited.value.takeIf { isNumber }
        val product = number?.toDoubleOrNull()?.let { product(it, factor) } ?: return null
        return when {
            isSpeed -> ScalarNode(product + "/" + inherited.value.substringAfter('/'), ScalarType.STRING, pos)
            '.' in product -> ScalarNode(product, ScalarType.FLOAT, pos)
            else -> ScalarNode(product, ScalarType.INT, pos)
        }
    }

    // Decimal arithmetic, so that 0.1 * 3 is 0.3.
    private fun product(
        number: Double,
        factor: Double,
    ): String? =
        if ((number * factor).isFinite()) {
            (BigDecimal.valueOf(number) * BigDecimal.valueOf(factor)).stripTrailingZeros().toPlainString()
        } else {
            null
        }

    private fun wrong(
        value: RawNode,
        message: String,
    ): Nothing? {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, value.pos)
        return null
    }
}

private fun isNull(node: RawNode) = node is ScalarNode && node.type == ScalarType.NULL

/** The value without positions. */
private fun content(node: RawNode): Any? =
    when (node) {
        is ScalarNode -> node.value.takeUnless { node.type == ScalarType.NULL }
        is ListNode -> node.items.map(::content)
        is MapNode -> node.entries.mapValues { content(it.value.value) }
    }
