package dev.roxandi.manimals.core.scheduler

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import kotlinx.coroutines.Job
import org.bukkit.Location
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.function.Consumer

@Tag("R-SIM-10")
class FoliaSchedulerTest {
    private val server = mockk<Server>(relaxed = true)
    private val plugin =
        mockk<Plugin>().also { plugin ->
            every { plugin.isEnabled } returns true
            every { plugin.server } returns server
        }
    private val jobs = Job()
    private val scheduler = FoliaScheduler(plugin, jobs)
    private val body = mockk<Entity>(relaxed = true)

    @Test
    fun `a stopped plugin accepts no work`() {
        every { plugin.isEnabled } returns false
        scheduler.forEachLoaded { error("global scan") }
        scheduler.runOnEntity(body) { error("disabled") }
        scheduler.runGlobal { error("disabled") }
        scheduler.runGlobalRepeating(1) { error("disabled") }
        scheduler.runAsync { error("disabled") }
        scheduler.runAtRegion(mockk()) { error("disabled") }
        verify(exactly = 0) {
            server.worlds
            server.isOwnedByCurrentRegion(body)
            server.globalRegionScheduler
            server.asyncScheduler
            server.regionScheduler
        }
    }

    @Test
    fun `startup uses chunk coordinates then rechecks residency and follows moving bodies`() {
        val world = mockk<World>()
        val chunk = mockk<org.bukkit.Chunk>()
        val regions = mutableListOf<Runnable>()
        val entities = mutableListOf<Runnable>()
        every { server.worlds } returns listOf(world)
        every { world.loadedChunks } returns arrayOf(chunk)
        every { chunk.x } returns -2
        every { chunk.z } returns 7
        every { server.regionScheduler.execute(plugin, world, -2, 7, capture(regions)) } returns Unit
        every { world.isChunkLoaded(-2, 7) } returnsMany listOf(false, true, true)
        every { world.getChunkAt(-2, 7) } returns chunk
        every { chunk.isEntitiesLoaded } returnsMany listOf(false, true)
        every { chunk.entities } returns arrayOf(body)
        every { body.scheduler.execute(plugin, capture(entities), null, 1L) } returns true
        every { body.isValid } returns true
        val seen = mutableListOf<Entity>()
        repeat(3) { scheduler.forEachLoaded { seen += it } }
        verify(exactly = 0) { chunk.entities }
        regions.forEach { it.run() }
        verify(exactly = 1) { chunk.entities }
        assertEquals(0, seen.size)
        entities.single().run()
        assertEquals(listOf(body), seen)
    }

    @Test
    fun `shutdown ownership is checked even after scheduling stops`() {
        jobs.cancel()
        every { server.isOwnedByCurrentRegion(body) } returnsMany listOf(true, false)
        assertEquals(true, scheduler.owns(body))
        assertEquals(false, scheduler.owns(body))
    }

    @Test
    fun `only owned entities run inline and delayed work follows the entity`() {
        val calls = mutableListOf<String>()
        val pending = mutableListOf<Runnable>()
        every { server.isOwnedByCurrentRegion(body) } returnsMany listOf(true, false)
        every { body.scheduler.execute(plugin, capture(pending), null, any()) } returns true
        scheduler.runOnEntity(body) { calls += "local" }
        scheduler.runOnEntity(body) { calls += "remote" }
        scheduler.runOnEntityLater(body, 5) { calls += "later" }
        assertEquals(listOf("local"), calls)
        verify { body.scheduler.execute(plugin, any(), null, 1L) }
        verify { body.scheduler.execute(plugin, any(), null, 5L) }
        pending.forEach { it.run() }
        assertEquals(listOf("local", "remote", "later"), calls)
        jobs.cancel()
        pending.forEach { it.run() }
        assertEquals(3, calls.size)
    }

    @Test
    fun `retirement never falls back to the caller or global thread`() {
        every { body.scheduler.execute(plugin, any(), null, any()) } returns false
        scheduler.runOnEntity(body) { error("retired") }
        verify(exactly = 1) { body.scheduler.execute(plugin, any(), null, 1L) }
        verify(exactly = 0) { server.globalRegionScheduler }
    }

    @Test
    fun `region global and async work use separate queues and stop with the core`() {
        val at = mockk<Location>()
        val region = mutableListOf<Runnable>()
        val global = mutableListOf<Runnable>()
        val callbacks = mutableListOf<Consumer<ScheduledTask>>()
        every { server.regionScheduler.execute(plugin, at, capture(region)) } returns Unit
        every { server.globalRegionScheduler.execute(plugin, capture(global)) } returns Unit
        every { server.asyncScheduler.runNow(plugin, capture(callbacks)) } returns mockk()
        every { server.globalRegionScheduler.runAtFixedRate(plugin, capture(callbacks), 2L, 2L) } returns mockk()
        val calls = mutableListOf<String>()
        scheduler.runAtRegion(at) { calls += "region" }
        scheduler.runGlobal { calls += "global" }
        scheduler.runAsync { calls += "async" }
        scheduler.runGlobalRepeating(2) { calls += "clock" }
        val task = mockk<ScheduledTask>(relaxed = true)

        fun drain() {
            region.single().run()
            global.single().run()
            callbacks.forEach { it.accept(task) }
        }
        assertEquals(0, calls.size)
        drain()
        assertEquals(listOf("region", "global", "async", "clock"), calls)
        jobs.cancel()
        drain()
        assertEquals(4, calls.size)
        verify { task.cancel() }
    }
}
