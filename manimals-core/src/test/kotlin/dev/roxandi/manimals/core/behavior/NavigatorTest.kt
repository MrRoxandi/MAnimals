package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.Cell
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NavigationLimits
import dev.roxandi.manimals.api.Navigator
import dev.roxandi.manimals.api.PathResult
import dev.roxandi.manimals.core.command.sampleSpecies
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.entity.Mob
import org.bukkit.util.Vector
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

@Tag("R-RIDE-12")
class NavigatorTest {
    @Test
    fun `the Paper adapter clears an existing route instead of sending a bad destination`() {
        val mob = mockk<Mob>(relaxed = true)
        val pathfinder = mob.pathfinder
        val effects = PaperEffects(mockk(), mockk())
        effects.walk(mob, Location(mockk<World>(), 1.0, 5.0, 2.0), 1.0)
        effects.walk(mob, Location(mob.world, 1.0, Double.POSITIVE_INFINITY, 2.0), 1.0)
        verify(exactly = 2) { pathfinder.stopPathfinding() }
        verify(exactly = 0) { pathfinder.moveTo(any<Location>(), any<Double>()) }
    }

    @Test
    fun `a carrier stops before routing invalid coordinates or another world`() {
        val mob = mockk<Mob>(relaxed = true)
        val api = mockk<MAnimals>(relaxed = true)
        val paths = CarrierPaths(api)
        paths.navigator =
            dev.roxandi.manimals.api
                .Navigator { _, _, _ -> error("invalid route") }
        paths.steer(mob, Location(mob.world, Double.NaN, 5.0, 0.5), 1.0)
        paths.steer(mob, Location(mockk<World>(), 0.5, 5.0, 0.5), 1.0)
        verify(exactly = 2) { mob.velocity = Vector() }
    }

    @Test
    fun `a wide flier avoids a blocked wing and stops at unloaded chunks`() {
        val api = mockk<MAnimals>(relaxed = true)
        val world = mockk<World>()
        val mob = mockk<Mob>(relaxed = true)
        val species = sampleSpecies().copy(movement = MovementClass.FLYING)
        val animal = mockk<Animal>()
        every { animal.species } returns species.id
        every { api.animals().get(mob) } returns animal
        every { api.species().get(species.id) } returns species
        every { api.protection() } returns null
        every { mob.world } returns world
        every { mob.isValid } returns true
        every { mob.location } answers { Location(world, 0.5, 5.0, 0.5) }
        every { mob.width } returns 2.5
        every { mob.height } returns 2.0
        every { mob.server.isOwnedByCurrentRegion(world, any<Int>(), any<Int>()) } returns true
        every { world.maxHeight } returns 20
        every { world.worldBorder.isInside(any()) } returns true
        every { world.minHeight } returns 0
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        val air = mockk<Block> { every { type } returns Material.AIR }
        val wall = mockk<Block> { every { type } returns Material.STONE }
        every { world.getBlockAt(any<Int>(), any<Int>(), any<Int>()) } returns air
        every { world.getBlockAt(2, 6, 1) } returns wall
        val paths = CarrierPaths(api)
        paths.navigator =
            dev.roxandi.manimals.api.Navigator { start, goal, clear ->
                assertEquals(false, clear(goal))
                start.copy(y = 6).takeIf(clear)
            }
        val goal = Location(world, 1.5, 5.0, 0.5)
        paths.steer(mob, goal, 0.25)
        verify { mob.velocity = Vector(0.0, 0.25, 0.0) }
        paths.navigator = Navigator { _, _, _ -> goal.cell() }
        assertEquals(PathResult.Blocked, paths.steer(mob, goal, 0.25))
        paths.navigator = Navigator { _, _, _ -> Cell(Int.MAX_VALUE, 5, 0) }
        assertEquals(PathResult.Blocked, paths.steer(mob, goal, 0.25))
        paths.navigator = Navigator { start, _, _ -> start.copy(y = 6) }
        assertEquals(PathResult.NoPath, paths.steer(mob, goal, 0.25, valid = { false }))
        verify(exactly = 1) { mob.velocity = any() }
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns false
        paths.steer(mob, goal, 0.25)
        verify { mob.velocity = Vector() }
    }

    @Test
    fun `native searches share a budget and validate the session again after planning`() {
        val paths = CarrierPaths(mockk(relaxed = true))
        val world = mockk<World>(relaxed = true)
        every { world.maxHeight } returns 100
        every { world.worldBorder.isInside(any()) } returns true
        every { world.isChunkLoaded(any<Int>(), any<Int>()) } returns true
        val goal = Location(world, 4.5, 5.0, 0.5)
        val brain = mockk<Brain>(relaxed = true)
        val mob = brain.body
        val finder = mob.pathfinder
        val path = mockk<com.destroystokyo.paper.entity.Pathfinder.PathResult>(relaxed = true)
        every { mob.world } returns world
        every { mob.isValid } returns true
        every { mob.location } answers { Location(world, 0.5, 5.0, 0.5) }
        every { mob.uniqueId } returns UUID(1, 1)
        every { finder.findPath(goal) } returns path
        every { finder.currentPath } returns path
        every { finder.moveTo(path, 1.0) } returns true
        every { finder.hasPath() } returns true
        every { path.points } returns listOf(goal)
        every { brain.species } returns sampleSpecies()
        every { brain.permits } returns { _, _ -> true }
        val travel = Travel()
        repeat(5) { assertNull(paths.native(brain, goal, 1.0, travel) { true }) }
        verify(exactly = 1) { finder.findPath(goal) }
        repeat(NavigationLimits.SEARCHES - 1) {
            assertEquals(PathResult.NoPath, paths.native(brain, goal, 1.0, Travel()) { false })
        }
        val waiting = Travel()
        repeat(30) {
            assertEquals(PathResult.Deferred, paths.native(brain, goal, 1.0, waiting) { true })
        }
        verify(exactly = 1) { finder.moveTo(path, 1.0) }
        paths.advance(1)
        assertNull(paths.native(brain, goal, 1.0, waiting) { true })
        verify(exactly = 2) { finder.moveTo(path, 1.0) }
        repeat(NavigationLimits.STEPS - 1) {
            val cached =
                Travel().apply {
                    observe(mob.location)
                    remember(1, goal.cell())
                }
            assertNull(paths.native(brain, goal, 1.0, cached) { true })
        }
        val before = paths.metrics().deferred
        assertEquals(PathResult.Deferred, paths.native(brain, goal, 1.0, waiting) { true })
        assertEquals(before + 1, paths.metrics().deferred)
        paths.advance(2)
        every { mob.isValid } returns false
        assertEquals(PathResult.NoPath, paths.native(brain, goal, 1.0, Travel()) { true })
        verify(exactly = 2) { finder.moveTo(path, 1.0) }
    }

    @Test
    fun `a carrier climbs over a wall and refuses sealed paths`() {
        val start = Cell(0, 0, 0)
        val end = Cell(4, 0, 0)
        var cell = start
        repeat(6) {
            cell =
                checkNotNull(
                    GridNavigator.next(cell, end) {
                        it.z == 0 && it.y >= 0 && (it.x != 2 || it.y > 0)
                    },
                )
        }
        assertEquals(end, cell)
        assertNull(GridNavigator.next(start, end) { false })
        assertNull(GridNavigator.next(start, start) { true })
    }
}
