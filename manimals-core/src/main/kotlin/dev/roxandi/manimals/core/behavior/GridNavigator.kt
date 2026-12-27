package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Cell
import dev.roxandi.manimals.api.NavigationLimits
import dev.roxandi.manimals.api.Navigator
import dev.roxandi.manimals.engine.navigation.Waypoint
import dev.roxandi.manimals.engine.navigation.route
import org.bukkit.Location
import kotlin.math.abs
import kotlin.math.floor

internal fun Location.cell() = Cell(blockX, blockY, blockZ)

internal fun Cell.point() = Waypoint(x, y.toDouble(), z)

internal fun Waypoint.cell() = Cell(x, floor(y).toInt(), z)

internal object GridNavigator : Navigator {
    override fun next(
        start: Cell,
        goal: Cell,
        passable: (Cell) -> Boolean,
    ): Cell? =
        route(start.point(), goal.point(), false, NavigationLimits.NODES) { _, step ->
            step.takeIf { passable(it.cell()) }
        }.firstOrNull()?.cell()
}

@Suppress("ReturnCount")
internal fun Navigator.plan(
    start: Waypoint,
    goal: Waypoint,
    ground: Boolean,
    terrain: Terrain,
): List<Waypoint> {
    if (this === GridNavigator) {
        if (start.cell() == goal.cell()) return listOfNotNull(terrain.step(start, goal))
        return route(start, goal, ground, NavigationLimits.NODES, terrain::step)
    }
    val selected = choose(start.cell(), goal.cell(), terrain) ?: return emptyList()
    // A replacement may ignore passable or return a non-neighbour. Never trust its result.
    val dx = abs(selected.x.toLong() - start.x)
    val dz = abs(selected.z.toLong() - start.z)
    val dy = abs(selected.y - start.y)
    val adjacent = if (ground) dx + dz == 1L && dy <= 1 else dx + dy + dz == 1.0
    return if (adjacent) listOfNotNull(terrain.step(start, selected.point())) else emptyList()
}

private fun Navigator.choose(
    start: Cell,
    goal: Cell,
    terrain: Terrain,
): Cell? {
    val thread = Thread.currentThread()
    var probes = NavigationLimits.NODES * DIRECTIONS
    var active: Terrain? = terrain
    return try {
        next(start, goal) {
            Thread.currentThread() === thread && --probes >= 0 && active?.step(it.point(), it.point()) != null
        }
    } finally {
        active = null
    }
}

private const val DIRECTIONS = 6
