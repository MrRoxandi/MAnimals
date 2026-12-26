package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Cell
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NavigationLimits
import dev.roxandi.manimals.core.scheduler.regionized
import dev.roxandi.manimals.engine.navigation.Waypoint
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Mob
import org.bukkit.util.BoundingBox
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

internal const val CENTER = 0.5
private const val CHUNK_SHIFT = 4
private const val MAX_SIZE = 8.0
private val HAZARDS =
    setOf(Material.LAVA, Material.FIRE, Material.SOUL_FIRE, Material.POWDER_SNOW, Material.MAGMA_BLOCK)

private class Tile(
    val type: Material,
    val boxes: Collection<BoundingBox>,
) {
    var allowed: Boolean? = null
}

/** One synchronous probe. Never reuse collision or policy observations on the next turn. */
@Suppress("LongParameterList", "ReturnCount")
internal class Terrain(
    private val mob: Mob,
    private val mode: MovementClass,
    width: Double,
    private val height: Double,
    private val ceiling: Int,
    private val allowed: (Location) -> Boolean,
) {
    private val world = mob.world
    private val radius = width * CENTER
    private val tiles = mutableMapOf<Cell, Tile>()
    private val ground = mode == MovementClass.GROUND
    private val flying = mode == MovementClass.FLYING || mode == MovementClass.HOVER
    private val valid = width > 0 && width <= MAX_SIZE && height > 0 && height <= MAX_SIZE

    fun step(
        from: Waypoint,
        to: Waypoint,
    ): Waypoint? {
        if (!valid) return null
        val y = if (ground) surface(to.x, from.y, to.z) ?: return null else to.y
        if (abs(y - from.y) > 1 || (flying && y > ceiling)) return null
        val next = to.copy(y = y)
        val start = Location(world, from.x + CENTER, from.y, from.z + CENTER)
        return next.takeIf { clear(start, it) }
    }

    fun safe(
        from: Waypoint,
        here: Location,
        next: Waypoint,
    ) = step(from, next) == next && clear(here, next)

    // Ascend before crossing a riser; cross the lip before descending. Check both vertical sweeps.
    private fun clear(
        here: Location,
        next: Waypoint,
    ): Boolean {
        if (!valid || (flying && maxOf(here.y, next.y) > ceiling)) return false
        val x = next.x + CENTER
        val z = next.z + CENTER
        if (abs(here.x - x) > 2 || abs(here.z - z) > 2 || abs(here.y - next.y) > 2) return false
        if (!ground) {
            val end = box(x, next.y, z)
            if (mode == MovementClass.WATER && !free(end)) return false
            return free(box(here.x, here.y, here.z).union(end))
        }
        val top = maxOf(here.y, next.y)
        val across = box(here.x, top, here.z).union(box(x, top, z))
        if (!free(across)) return false
        if (here.y < top && !free(box(here.x, here.y, here.z).union(box(here.x, top, here.z)))) return false
        return next.y >= top || free(box(x, next.y, z).union(box(x, top, z)))
    }

    private fun box(
        x: Double,
        y: Double,
        z: Double,
    ) = BoundingBox(x - radius, y, z - radius, x + radius, y + height, z + radius)

    private fun surface(
        x: Int,
        y: Double,
        z: Int,
    ): Double? {
        val feet = box(x + CENTER, y, z + CENTER)
        for (level in ceil(y).toInt() downTo floor(y).toInt() - 2) {
            val tile = tile(x, level, z) ?: return null
            if (tile.type in HAZARDS) return null
            val top =
                tile.boxes
                    .filter { it.maxX > feet.minX && it.minX < feet.maxX && it.maxZ > feet.minZ && it.minZ < feet.maxZ }
                    .maxOfOrNull { it.maxY }
            if (top != null && top <= y + 1) return top
        }
        return null
    }

    private fun free(box: BoundingBox): Boolean {
        if (box.minY <= world.minHeight || box.maxY > world.maxHeight) return false
        val border = world.worldBorder
        if (!border.isInside(Location(world, box.minX, box.minY, box.minZ)) ||
            !border.isInside(Location(world, box.maxX, box.minY, box.maxZ))
        ) {
            return false
        }
        for (x in floor(box.minX).toInt() until ceil(box.maxX).toInt()) {
            for (z in floor(box.minZ).toInt() until ceil(box.maxZ).toInt()) {
                if (!column(box, x, z)) return false
            }
        }
        return true
    }

    private fun column(
        box: BoundingBox,
        x: Int,
        z: Int,
    ): Boolean {
        val feet = floor(box.minY).toInt()
        // Fences and walls extend above the block that owns their collision shape.
        for (y in feet - 1 until ceil(box.maxY).toInt()) {
            val tile = tile(x, y, z) ?: return false
            if (tile.boxes.any(box::overlaps)) return false
            if (y < feet) continue
            if (tile.type in HAZARDS) return false
            if (mode == MovementClass.WATER && y == feet && tile.type != Material.WATER) return false
            if (mode != MovementClass.WATER && tile.type == Material.WATER) return false
            val permitted = tile.allowed ?: allowed(Location(world, x + CENTER, y.toDouble(), z + CENTER))
            tile.allowed = permitted
            if (!permitted) return false
        }
        return true
    }

    private fun tile(
        x: Int,
        y: Int,
        z: Int,
    ): Tile? {
        val key = Cell(x, y, z)
        tiles[key]?.let { return it }
        if (tiles.size >= NavigationLimits.BLOCKS || y !in world.minHeight until world.maxHeight) return null
        val cx = x shr CHUNK_SHIFT
        val cz = z shr CHUNK_SHIFT
        if (regionized && !mob.server.isOwnedByCurrentRegion(world, cx, cz)) return null
        if (!world.isChunkLoaded(cx, cz)) return null
        val block = world.getBlockAt(x, y, z)
        val type = block.type
        val boxes =
            when {
                type.isAir || type == Material.WATER -> {
                    emptyList()
                }

                type.isOccluding -> {
                    val cube = BoundingBox(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
                    listOf(cube.shift(x.toDouble(), y.toDouble(), z.toDouble()))
                }

                else -> {
                    block.collisionShape.boundingBoxes.map {
                        it.clone().shift(x.toDouble(), y.toDouble(), z.toDouble())
                    }
                }
            }
        return Tile(type, boxes).also { tiles[key] = it }
    }
}
