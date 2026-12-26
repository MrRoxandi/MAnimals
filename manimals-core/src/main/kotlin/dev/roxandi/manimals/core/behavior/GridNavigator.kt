package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Cell
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.Navigator
import dev.roxandi.manimals.api.providers.ProtectionFlags
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.util.Vector
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.ceil

/** Replan one short step at a time; a distant or obstructed target cannot monopolise the region thread. */
internal object GridNavigator : Navigator {
    private const val LIMIT = 48

    private data class Step(
        val at: Cell,
        val first: Cell,
        val cost: Int,
        val distance: Int,
    )

    override fun next(
        start: Cell,
        goal: Cell,
        passable: (Cell) -> Boolean,
    ): Cell? {
        fun distance(c: Cell) = abs(c.x - goal.x) + abs(c.y - goal.y) + abs(c.z - goal.z)
        val open = PriorityQueue(compareBy<Step> { it.cost + it.distance }.thenBy { it.distance })
        val visited = hashSetOf(start)
        var best = Step(start, start, 0, distance(start))
        open.add(best)
        for (index in 0 until LIMIT) {
            val step = open.poll() ?: return null
            if (step.distance < best.distance) best = step
            if (step.distance == 0) break
            for (cell in neighbours(step.at)) {
                if (!visited.add(cell) || !passable(cell)) continue
                val first = if (step.at == start) cell else step.first
                open.add(Step(cell, first, step.cost + 1, distance(cell)))
            }
        }
        return best.first.takeUnless { it == start }
    }

    private fun neighbours(c: Cell) =
        listOf(
            c.copy(x = c.x + 1),
            c.copy(x = c.x - 1),
            c.copy(z = c.z + 1),
            c.copy(z = c.z - 1),
            c.copy(y = c.y + 1),
            c.copy(y = c.y - 1),
        )
}

@Suppress("ReturnCount")
internal class CarrierPaths(
    private val services: MAnimals,
) {
    @Volatile
    var navigator: Navigator = GridNavigator

    fun steer(
        mob: Mob,
        target: Location,
        speed: Double,
    ) {
        if (mob.passengers.any { it is Player } || mob.isLeashed) return
        if (!mob.canTarget(target)) {
            mob.velocity = Vector()
            return
        }
        val animal = services.animals().get(mob) ?: return
        val spec = services.species().get(animal.species) ?: return
        val movement =
            when (spec.movement) {
                MovementClass.AMPHIBIOUS -> if (mob.isInWater) MovementClass.WATER else MovementClass.GROUND
                else -> spec.movement
            }
        val here = mob.location
        val start = Cell(here.blockX, here.blockY, here.blockZ)
        val goal = Cell(target.blockX, target.blockY, target.blockZ)
        val ceiling = spec.riding?.flight?.maxHeight ?: mob.world.maxHeight
        val next = navigator.next(start, goal) { clear(mob, it, movement, ceiling) }
        move(mob, next, speed, movement)
    }

    private fun move(
        mob: Mob,
        next: Cell?,
        speed: Double,
        movement: MovementClass,
    ) {
        val here = mob.location
        val direction =
            if (next == null) {
                Vector()
            } else {
                Vector(next.x + CENTER, next.y.toDouble(), next.z + CENTER).subtract(here.toVector())
            }
        if (movement == MovementClass.GROUND) direction.y = 0.0 else mob.fallDistance = 0f
        val length = direction.length()
        if (length > 0) direction.multiply(speed.coerceAtMost(length) / length)
        if (direction.x != 0.0 || direction.z != 0.0) mob.setRotation(here.setDirection(direction).yaw, 0f)
        if (movement == MovementClass.GROUND) direction.y = mob.velocity.y
        mob.velocity = direction
    }

    private fun clear(
        mob: Mob,
        cell: Cell,
        movement: MovementClass,
        ceiling: Int,
    ): Boolean {
        val world = mob.world
        val (x, y, z) = cell
        val radius = ceil((mob.width - 1) * CENTER).toInt()
        val top = y + ceil(mob.height).toInt() - 1
        if (y <= world.minHeight || top >= world.maxHeight) return false
        for (i in x - radius..x + radius) {
            for (j in z - radius..z + radius) {
                if (!mob.server.isOwnedByCurrentRegion(world, i shr CHUNK_SHIFT, j shr CHUNK_SHIFT)) return false
                if (!world.isChunkLoaded(i shr CHUNK_SHIFT, j shr CHUNK_SHIFT)) return false
                if ((y..top).any { !world.getBlockAt(i, it, j).isPassable }) return false
            }
        }
        val block = world.getBlockAt(x, y, z)
        if (movement == MovementClass.GROUND) return block.getRelative(0, -1, 0).type.isSolid
        if (movement == MovementClass.WATER) return block.type == Material.WATER
        return y <= ceiling && services.protection()?.allowed(ProtectionFlags.FLY, block.location) != false
    }

    private companion object {
        const val CENTER = 0.5
        const val CHUNK_SHIFT = 4
    }
}
