package dev.roxandi.manimals.core.scheduler

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import kotlinx.coroutines.Job
import org.bukkit.Location
import org.bukkit.Server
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
    fun `startup does not enumerate worlds and a stopped plugin accepts no work`() {
        scheduler.forEachLoaded { error("global scan") }
        every { plugin.isEnabled } returns false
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
