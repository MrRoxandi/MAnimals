package dev.roxandi.manimals.core.scheduler

import org.bukkit.Location
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PaperSchedulerTest {
    private lateinit var mock: ServerMock

    @BeforeEach
    fun setUp() {
        mock = MockBukkit.mock()
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    @Test
    @Tag("R-SIM-10")
    fun `startup recovers entities loaded before listeners on Paper`() {
        val scheduler = PaperScheduler(MockBukkit.createMockPlugin())
        val world = mock.addSimpleWorld("farm")
        val pig = world.spawnEntity(Location(world, 0.0, 5.0, 0.0), EntityType.PIG)
        var visits = 0
        scheduler.forEachLoaded { if (it == pig) visits++ }
        assertEquals(1, visits)
    }

    @Test
    fun `all four kinds of work are scheduled`() {
        val plugin = MockBukkit.createMockPlugin()
        val scheduler = PaperScheduler(plugin)
        val world = mock.addSimpleWorld("world")
        val entity = world.spawnEntity(Location(world, 0.0, 0.0, 0.0), EntityType.PIG)
        // The async task adds from its own thread.
        val calls = CopyOnWriteArrayList<String>()

        scheduler.runOnEntity(entity) { calls += "entity" }
        scheduler.runAtRegion(Location(world, 0.0, 0.0, 0.0)) { calls += "region" }
        scheduler.runGlobal { calls += "global" }
        val ran = CountDownLatch(1)
        scheduler.runAsync {
            assertFalse(mock.isPrimaryThread)
            calls += "async"
            ran.countDown()
        }
        mock.scheduler.performTicks(2)
        assertTrue(ran.await(5, TimeUnit.SECONDS))
        assertEquals(setOf("entity", "region", "global", "async"), calls.toSet())
    }

    @Test
    fun `entity work from the server thread runs without a task of its own`() {
        val scheduler = PaperScheduler(MockBukkit.createMockPlugin())
        val world = mock.addSimpleWorld("world")
        val entity = world.spawnEntity(Location(world, 0.0, 0.0, 0.0), EntityType.PIG)
        var ran = false

        scheduler.runOnEntity(entity) { ran = true }

        // No server tick passed: a queued task would not have run yet.
        assertTrue(ran)
    }

    @Test
    fun `entity work from another thread waits for the server thread`() {
        val scheduler = PaperScheduler(MockBukkit.createMockPlugin())
        val world = mock.addSimpleWorld("world")
        val entity = world.spawnEntity(Location(world, 0.0, 0.0, 0.0), EntityType.PIG)
        var ran = false

        Thread { scheduler.runOnEntity(entity) { ran = true } }.apply {
            start()
            join()
        }
        assertFalse(ran)

        mock.scheduler.performTicks(1)
        assertTrue(ran)
    }

    @Test
    fun `queued results are discarded if shutdown starts before delivery`() {
        val jobs = kotlinx.coroutines.SupervisorJob()
        val scheduler = PaperScheduler(MockBukkit.createMockPlugin(), jobs)
        var delivered = false
        scheduler.runGlobal { delivered = true }
        jobs.cancel()
        mock.scheduler.performTicks(1)
        assertFalse(delivered)
    }

    @Test
    @Tag("R-SIM-05")
    fun `cancelling the jobs of the plugin stops its async work`() {
        val plugin = MockBukkit.createMockPlugin()
        val jobs = kotlinx.coroutines.SupervisorJob()
        val scheduler = PaperScheduler(plugin, jobs)
        val ran = CountDownLatch(1)

        jobs.cancel()
        scheduler.runAsync { ran.countDown() }

        assertFalse(ran.await(300, TimeUnit.MILLISECONDS))
    }
}
