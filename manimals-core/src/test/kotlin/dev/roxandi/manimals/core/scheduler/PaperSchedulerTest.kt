package dev.roxandi.manimals.core.scheduler

import org.bukkit.Location
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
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
            calls += "async"
            ran.countDown()
        }
        mock.scheduler.performTicks(2)
        assertTrue(ran.await(5, TimeUnit.SECONDS))
        assertEquals(setOf("entity", "region", "global", "async"), calls.toSet())
    }
}
