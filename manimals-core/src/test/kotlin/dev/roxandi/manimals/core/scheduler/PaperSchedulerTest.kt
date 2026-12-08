package dev.roxandi.manimals.core.scheduler

import org.bukkit.Location
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock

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
        val calls = mutableListOf<String>()

        scheduler.runOnEntity(entity) { calls += "entity" }
        scheduler.runAtRegion(Location(world, 0.0, 0.0, 0.0)) { calls += "region" }
        scheduler.runGlobal { calls += "global" }
        scheduler.runAsync { calls += "async" }
        mock.scheduler.performTicks(2)
        assertEquals(setOf("entity", "region", "global", "async"), calls.toSet())
    }
}
