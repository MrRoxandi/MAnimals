package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NavigationLimits
import dev.roxandi.manimals.engine.navigation.Waypoint
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Mob
import org.bukkit.util.BoundingBox
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

@Tag("MA-S08")
class TerrainTest {
    private val world = mockk<World>()
    private val mob = mockk<Mob>()
    private val start = Waypoint(0, 5.0, 0)
    private val next = start.copy(x = 1)
    private val cube = BoundingBox(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    private val air = block(Material.AIR)
    private val rock = block(Material.STONE, cube)

    init {
        every { mob.world } returns world
        every { mob.location } answers { Location(world, 0.5, 5.0, 0.5) }
        every { world.maxHeight } returns 16
        every { world.minHeight } returns 0
        every { world.worldBorder.isInside(any()) } returns true
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } answers {
            if (secondArg<Int>() == 4) rock else air
        }
    }

    private fun block(
        material: Material,
        vararg boxes: BoundingBox,
    ): Block =
        mockk {
            every { type } returns material
            every { collisionShape.boundingBoxes } returns boxes.toList()
        }

    private fun terrain(
        mode: MovementClass = MovementClass.GROUND,
        width: Double = 0.6,
        height: Double = 1.6,
        allowed: (Location) -> Boolean = { true },
    ) = Terrain(mob, mode, width, height, 8, allowed)

    @Test
    fun `steps have real surface heights and require headroom on both sides`() {
        every { world.getBlockAt(1, 5, 0) } returns rock
        val up = next.copy(y = 6.0)
        assertEquals(up, terrain().step(start, next))
        assertEquals(start, terrain().step(up, start.copy(y = 6.0)))
        every { world.getBlockAt(0, 7, 0) } returns rock
        assertNull(terrain().step(start, next))
        every { world.getBlockAt(0, 7, 0) } returns air
        val slab = block(Material.STONE_SLAB, BoundingBox(0.0, 0.0, 0.0, 1.0, 0.5, 1.0))
        every { world.getBlockAt(1, 5, 0) } returns slab
        assertEquals(next.copy(y = 5.5), terrain().step(start, next))
        val stair = block(Material.STONE_STAIRS, BoundingBox(0.5, 0.0, 0.0, 1.0, 1.0, 1.0))
        every { world.getBlockAt(1, 5, 0) } returns stair
        assertEquals(up, terrain().step(start, next))
        every { world.getBlockAt(1, 5, 0) } returns block(Material.OAK_FENCE, BoundingBox(0.4, 0.0, 0.4, 0.6, 1.5, 0.6))
        assertNull(terrain().step(start, next))
    }

    @Test
    fun `a full block climb between slab tops fits only with headroom`() {
        val slab = block(Material.STONE_SLAB, BoundingBox(0.0, 0.0, 0.0, 1.0, 0.5, 1.0))
        every { world.getBlockAt(0, 5, 0) } returns slab
        every { world.getBlockAt(1, 5, 0) } returns rock
        every { world.getBlockAt(1, 6, 0) } returns slab
        val lower = start.copy(y = 5.5)
        val upper = next.copy(y = 6.5)
        assertEquals(upper, terrain().step(lower, next.copy(y = 5.5)))
        assertEquals(lower, terrain().step(upper, start.copy(y = 6.5)))
        every { world.getBlockAt(1, 8, 0) } returns rock
        assertNull(terrain().step(lower, next))
        every { world.getBlockAt(1, 8, 0) } returns air
        every { world.getBlockAt(1, 6, 0) } returns rock
        assertNull(terrain().step(lower, next))
    }

    @Test
    fun `closed door blocks the swept path even if both centres are clear`() {
        val door = block(Material.OAK_DOOR, BoundingBox(0.0, 0.0, 0.0, 0.1, 1.0, 1.0))
        every { world.getBlockAt(1, 5, 0) } returns door
        every { world.getBlockAt(1, 6, 0) } returns door
        assertNull(terrain().step(start, next))
        every { world.getBlockAt(1, 5, 0) } returns air
        every { world.getBlockAt(1, 6, 0) } returns air
        every { world.getBlockAt(1, 5, 1) } returns rock
        every { world.getBlockAt(1, 6, 0) } returns rock
        assertEquals(next, terrain(height = 0.9).step(start, next))
        assertNull(terrain(width = 1.2, height = 0.9).step(start, next))
        assertNull(terrain().step(start, next))
    }

    @Test
    fun `water and dry ground are distinct and unsupported drops fail`() {
        every { world.getBlockAt(1, 4, 0) } returns air
        assertNull(terrain().step(start, next))
        assertNull(terrain(MovementClass.WATER).step(start, next))
        val water = block(Material.WATER)
        every { world.getBlockAt(any<Int>(), 5, 0) } returns water
        assertEquals(next, terrain(MovementClass.WATER).step(start, next))
        assertNull(terrain(MovementClass.WATER).step(start, start.copy(y = 6.0)))
        assertNull(terrain().step(start, next))
        assertNull(terrain(MovementClass.HOVER).step(start, next))
    }

    @Test
    fun `flight and hover respect wing permissions ceiling and chunk edges`() {
        for (mode in listOf(MovementClass.HOVER, MovementClass.FLYING)) {
            assertNull(terrain(mode, width = 2.0) { it.blockZ != 1 }.step(start, next))
            assertNull(terrain(mode).step(start.copy(y = 8.0), start.copy(y = 9.0)))
            assertEquals(next, terrain(mode).step(start, next))
        }
        every { world.isChunkLoaded(1, any<Int>()) } returns false
        assertNull(terrain(MovementClass.FLYING, 1.2).step(start.copy(x = 14), next.copy(x = 15)))
        verify(exactly = 0) { world.getBlockAt(16, any<Int>(), any<Int>()) }
    }

    @Test
    fun `deferred animals get a turn before fresh requests and idle tickets expire`() {
        val budget = WorkBudget(2)
        val ids = List(6) { UUID(1, it.toLong()) }
        repeat(3) { tick ->
            assertEquals(ids.drop(tick * 2).take(2), ids.filter { budget.take(tick.toLong(), it) })
        }
        assertEquals(6, budget.served)
        assertEquals(12, budget.deferred)
        assertTrue(budget.take(10, UUID(2, 1)))
        assertTrue(NavigationLimits.SEARCHES > 0)
    }
}
