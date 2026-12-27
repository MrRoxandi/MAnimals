package dev.roxandi.manimals.core

import dev.roxandi.manimals.core.db.DbWriter
import dev.roxandi.manimals.core.time.NanoClock
import dev.roxandi.manimals.core.time.Phase
import dev.roxandi.manimals.core.time.RuntimeTimings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.plugin.PluginMock
import java.nio.file.Path

class PeriodicTickTest {
    @TempDir
    lateinit var root: Path

    private lateinit var plugin: PluginMock

    @BeforeEach
    fun setUp() {
        MockBukkit.mock()
        plugin = MockBukkit.createMockPlugin("MAnimals")
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    @Test
    fun `timing is opt in and counts scheduled work once`() {
        val core = MAnimalsCore(plugin, root)
        core.runServerTick()
        assertEquals(0L, core.timings.calls(Phase.TICK))
        core.timings.enabled = true
        repeat(19) { core.runServerTick() }
        assertEquals(19L, core.timings.calls(Phase.TICK))
        assertEquals(10L, core.timings.calls(Phase.ANIMATION))
        assertEquals(1L, core.timings.calls(Phase.DEBUG))
        assertEquals(0L, core.timings.calls(Phase.MODEL))
    }

    @Test
    fun `writer separates queue delay from task cost and drains outstanding work`() {
        var now = 0L
        val timings = RuntimeTimings(NanoClock { now++ })
        timings.enabled = true
        DbWriter().use { writer ->
            writer.timings = timings
            writer.submit { now += 10 }
        }
        assertEquals(1L, timings.nanos(Phase.DB_WAIT))
        assertEquals(11L, timings.nanos(Phase.DB_WORK))
        assertEquals(0L, timings.waiting)
    }

    @Test
    fun `periodic tasks follow server ticks at any time scale`() {
        val cases = listOf(0.0 to 0L, 2.5 to 3_000L, 40.0 to 48_000L)
        cases.forEach { (scale, expectedGameTicks) ->
            val core = MAnimalsCore(plugin, root)
            core.timeScale(scale)
            var animated = 0
            var debugged = 0
            var saved = 0
            repeat(1_200) {
                core.runServerTick(
                    animate = { animated++ },
                    debug = { debugged++ },
                    save = { saved++ },
                )
            }
            assertEquals(600, animated, "animate at scale $scale")
            assertEquals(60, debugged, "debug at scale $scale")
            assertEquals(1, saved, "save at scale $scale")
            assertEquals(expectedGameTicks, core.clock.tick, "game clock at scale $scale")
        }
    }
}
