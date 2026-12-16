package dev.roxandi.manimals.core.scheduler

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Chunk
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-SIM-10")
class RegionQueriesTest {
    @Test
    fun `LOD does not read the world or bounds of a foreign player`() {
        val server = mockk<Server>()
        val world = mockk<World>()
        val local = mockk<Player>()
        val foreign = mockk<Player>()
        val box = BoundingBox(-5.0, 0.0, -5.0, 5.0, 8.0, 5.0)
        every { server.onlinePlayers } returns listOf(foreign, local)
        every { server.isOwnedByCurrentRegion(local) } returns true
        every { server.isOwnedByCurrentRegion(foreign) } returns false
        every { local.world } returns world
        every { local.boundingBox } returns BoundingBox(0.0, 0.0, 0.0, 1.0, 2.0, 1.0)
        assertEquals(listOf(local), ownedPlayers(server, world, box))
        every { local.world } returns mockk<World>()
        assertEquals(emptyList<Player>(), ownedPlayers(server, world, box))
        every { local.world } returns world
        assertEquals(emptyList<Player>(), ownedPlayers(server, world, box.shift(40.0, 0.0, 0.0)))
        verify(exactly = 0) {
            foreign.world
            foreign.boundingBox
        }
    }

    @Test
    fun `a query across zero skips foreign and unloaded chunks before reading contents`() {
        val server = mockk<Server>()
        val world = mockk<World>()
        val chunk = mockk<Chunk>()
        val inside = mockk<Entity>()
        val outside = mockk<Entity>()
        val moved = mockk<Entity>()
        val box = BoundingBox(-2.0, 0.0, 1.0, 17.0, 5.0, 8.0)
        every { server.isOwnedByCurrentRegion(world, any<Int>(), any<Int>()) } returns false
        every { server.isOwnedByCurrentRegion(world, -1, 0) } returns true
        every { server.isOwnedByCurrentRegion(world, 1, 0) } returns true
        every { world.isChunkLoaded(-1, 0) } returns true
        every { world.isChunkLoaded(1, 0) } returns false
        every { world.getChunkAt(-1, 0) } returns chunk
        every { chunk.isEntitiesLoaded } returnsMany listOf(false, true)
        every { chunk.entities } returns arrayOf(inside, outside, moved)
        every { server.isOwnedByCurrentRegion(any<Entity>()) } returns true
        every { server.isOwnedByCurrentRegion(moved) } returns false
        every { inside.boundingBox } returns BoundingBox(-1.0, 1.0, 1.0, 0.0, 2.0, 2.0)
        every { outside.boundingBox } returns BoundingBox(-8.0, 1.0, 1.0, -7.0, 2.0, 2.0)
        assertEquals(emptyList<Entity>(), ownedEntities(server, world, box))
        assertEquals(listOf(inside), ownedEntities(server, world, box))
        verify(exactly = 1) { chunk.entities }
        verify(exactly = 0) {
            world.isChunkLoaded(0, 0)
            world.getChunkAt(1, 0)
            moved.boundingBox
        }
    }
}
