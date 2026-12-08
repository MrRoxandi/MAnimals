package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.ListNode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.readNumber
import dev.roxandi.manimals.engine.config.shorten

// A name that can be written in an expression without quotes.
private val NAME = Regex("[a-z_][a-z0-9_]*")

/** A named piecewise linear function of `curve(name, x)`. [readCurves] makes it, with x strictly growing. */
class Curve internal constructor(
    private val points: List<Pair<Double, Double>>,
) {
    /** Linear between two points; before the first and after the last one, the value of that point. */
    fun at(x: Double): Double {
        require(!x.isNaN()) { "the argument of a curve is not a number" }
        val found = points.binarySearchBy(x) { it.first }
        val next = -found - 1
        return when {
            found >= 0 -> points[found].second
            next == 0 -> points.first().second
            next == points.size -> points.last().second
            else -> between(points[next - 1], points[next], x)
        }
    }

    private fun between(
        from: Pair<Double, Double>,
        to: Pair<Double, Double>,
        x: Double,
    ): Double {
        val share = (x - from.first) / (to.first - from.first)
        // Not from + (to - from) * share: the difference of two huge values is infinite.
        return from.second * (1 - share) + to.second * share
    }
}

/** The curves of one `curves.yml`. A wrong curve gives a diagnostic and is left out. */
fun readCurves(
    root: MapNode,
    diagnostics: MutableList<Diagnostic>,
): Map<String, Curve> {
    val curves = LinkedHashMap<String, Curve>()
    root.entries.forEach { (name, entry) ->
        if (name == "config-version") return@forEach
        if (!NAME.matches(name)) {
            val message = "a curve name is a-z, 0-9 and _, not starting with a digit, got \"${shorten(name)}\""
            diagnostics += wrongCurve(message, entry.key.pos)
        } else {
            readCurve(entry.value, diagnostics)?.let { curves[name] = it }
        }
    }
    return curves
}

private fun readCurve(
    node: RawNode,
    diagnostics: MutableList<Diagnostic>,
): Curve? {
    val items = (node as? ListNode)?.items.orEmpty()
    val points = ArrayList<Pair<Double, Double>>(items.size)
    var problem =
        "a curve is a list of at least two points [x, y]".takeIf { items.size < 2 }?.let { wrongCurve(it, node.pos) }
    for (item in items) {
        if (problem != null) break
        val point = readPoint(item)
        val previous = points.lastOrNull()
        when {
            point == null -> {
                problem = wrongCurve("a point is [x, y] with two numbers", item.pos)
            }

            previous != null && point.first <= previous.first -> {
                val message = "x must grow from point to point: ${point.first} comes after ${previous.first}"
                problem = wrongCurve(message, item.pos)
            }

            else -> {
                points += point
            }
        }
    }
    problem?.let { diagnostics += it }
    return if (problem == null) Curve(points) else null
}

private fun readPoint(node: RawNode): Pair<Double, Double>? {
    val numbers = (node as? ListNode)?.items?.map { item -> (item as? ScalarNode)?.let { readNumber(it.value) } }
    val x = numbers?.getOrNull(0)
    val y = numbers?.getOrNull(1)
    return if (numbers?.size == 2 && x != null && y != null) x to y else null
}

private fun wrongCurve(
    message: String,
    at: SourcePos,
) = Diagnostic(DiagnosticCode.WRONG_VALUE, message, at)
