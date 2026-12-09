package dev.roxandi.manimals.adapter.zmenu

import org.bukkit.Location
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.plugin.PluginMock

/** Without zMenu the card is off: MockBukkit has no zMenu, which is the same state as a server without the plugin. */
class ZMenuMenusTest {
    private lateinit var server: ServerMock
    private lateinit var plugin: PluginMock

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
        server.addSimpleWorld("world")
        plugin = MockBukkit.createMockPlugin("MAnimals")
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    @Test
    fun `without zMenu nothing is installed, opened or taken away`() {
        val menus = ZMenuMenus(plugin)

        assertFalse(menus.install("size: 27\nitems: {}\n"))
        menus.open(server.addPlayer().also { it.teleport(Location(server.getWorld("world"), 0.0, 5.0, 0.0)) })
        menus.uninstall()
    }
}
