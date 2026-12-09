package dev.roxandi.manimals.core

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
