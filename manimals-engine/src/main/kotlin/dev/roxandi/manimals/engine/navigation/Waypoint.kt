package dev.roxandi.manimals.engine.navigation

import java.util.PriorityQueue
import kotlin.math.abs

/** Feet over a block centre, including partial-height surfaces. */
public data class Waypoint(
    val x: Int,
    val y: Double,
    val z: Int,
)

private const val WEIGHT = 1.25

private class Node(
    val point: Waypoint,
    val parent: Node?,
    val cost: Double,
    val remaining: Double,
) {
    fun path() =
        generateSequence(this) { it.parent }
            .takeWhile { it.parent != null }
            .map { it.point }
            .toList()
            .asReversed()
}

/**
 * Weighted A* with a hard expansion budget. [step] projects a horizontal neighbour onto its
 * support for ground movement, or returns null for an unsafe edge. On budget exhaustion only
 * a route that makes progress is useful. Equal-cost flight paths gain height before crossing.
 */
@Suppress("ReturnCount")
public fun route(
    start: Waypoint,
    goal: Waypoint,
    ground: Boolean,
    limit: Int,
    step: (Waypoint, Waypoint) -> Waypoint?,
): List<Waypoint> {
    fun distance(p: Waypoint) = abs(p.x - goal.x) + abs(p.z - goal.z) + abs(p.y - goal.y)
    val open = PriorityQueue(compareBy<Node> { it.cost + WEIGHT * it.remaining }.thenByDescending { it.point.y })
    val costs = hashMapOf(start to 0.0)
    var best = Node(start, null, 0.0, distance(start))
    open.add(best)
    repeat(limit) {
        val current = open.poll() ?: return emptyList()
        val p = current.point
        if (p == goal) return current.path()
        if (current.cost != costs[p]) return@repeat
        if (current.remaining < best.remaining) best = current

        fun visit(candidate: Waypoint) {
            val point = step(p, candidate) ?: return
            val rise = abs(point.y - p.y)
            if (rise > 1.0) return
            val cost = current.cost + 1.0 + if (ground) rise else 0.0
            if (cost >= (costs[point] ?: Double.POSITIVE_INFINITY)) return
            costs[point] = cost
            open.add(Node(point, current, cost, distance(point)))
        }
        visit(p.copy(x = p.x + 1))
        visit(p.copy(x = p.x - 1))
        visit(p.copy(z = p.z + 1))
        visit(p.copy(z = p.z - 1))
        if (!ground) {
            visit(p.copy(y = p.y + 1))
            visit(p.copy(y = p.y - 1))
        }
    }
    return best.path()
}
