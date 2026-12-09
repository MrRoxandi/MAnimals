package dev.roxandi.manimals.bridge.placeholderapi

import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PlaceholderService
import dev.roxandi.manimals.testkit.FakeRegistries
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock

private class FakeValues(
    private val values: Map<String, String>,
) : PlaceholderService {
    override val id: NamespacedId = NamespacedId.of("core")

    override fun value(
        key: String,
        player: Player?,
    ): String? = values[key]
}

class PlaceholderApiBridgeTest {
    private lateinit var server: ServerMock

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    @Test
    @Tag("R-BRG-07")
    fun `the expansion shows the values of the service as manimals placeholders`() {
        MockBukkit.createMockPlugin("PlaceholderAPI")
        val registries = FakeRegistries()
        registries.placeholders.register(FakeValues(mapOf("count" to "5", "mount_mood" to "fear")))
        val bridge = PlaceholderApiBridge("test")
        bridge.onLoad(registries)

        val expansion = bridge.expansion ?: error("no expansion without the plugin check")
        assertEquals("manimals", expansion.getIdentifier())
        assertTrue("%manimals_mount_stamina%" in expansion.placeholders, expansion.placeholders.toString())
        val player = server.addPlayer()
        assertEquals("5", expansion.onRequest(player, "count"))
        assertEquals("fear", expansion.onRequest(player, "mount_mood"))
        // Known but without a value: an empty string, not a raw placeholder.
        assertEquals("", expansion.onRequest(player, "mount_stamina"))
        // An unknown key stays a placeholder of PlaceholderAPI.
        assertNull(expansion.onRequest(player, "nope"))
        // The provider of `papi()` replaces the placeholders of the plugin.
        assertEquals(
            NamespacedId.of("placeholderapi"),
            registries.placeholderProviders.get(NamespacedId.of("placeholderapi"))?.id,
        )
    }

    @Test
    @Tag("R-BRG-07")
    fun `the expansion is registered once and unregistered once`() {
        MockBukkit.createMockPlugin("PlaceholderAPI")
        val registries = FakeRegistries()
        registries.placeholders.register(FakeValues(mapOf("count" to "5")))
        val calls = mutableListOf<String>()
        val bridge =
            PlaceholderApiBridge(
                "test",
                register = { calls += "register ${it.getIdentifier()}" },
                unregister = { calls += "unregister ${it.getIdentifier()}" },
            )
        bridge.onLoad(registries)
        bridge.onEnable(SNAPSHOT)
        bridge.onEnable(SNAPSHOT)
        bridge.onDisable()
        bridge.onDisable()
        assertEquals(listOf("register manimals", "unregister manimals"), calls)
        // A disable before an enable has nothing to unregister.
        PlaceholderApiBridge("test").onDisable()
    }

    @Test
    fun `the author, the version and the persistence of the expansion are set`() {
        MockBukkit.createMockPlugin("PlaceholderAPI")
        val registries = FakeRegistries()
        registries.placeholders.register(FakeValues(emptyMap()))
        val bridge = PlaceholderApiBridge("1.2.3")
        bridge.onLoad(registries)
        val expansion = bridge.expansion ?: error("no expansion")
        assertEquals("Roxandi", expansion.getAuthor())
        assertEquals("1.2.3", expansion.getVersion())
        assertTrue(expansion.persist())
        assertEquals(KEYS.size, expansion.placeholders.size)
    }

    @Test
    @Tag("R-BRG-01")
    fun `without a service of the core there is no expansion`() {
        MockBukkit.createMockPlugin("PlaceholderAPI")
        val bridge = PlaceholderApiBridge("test")
        bridge.onLoad(FakeRegistries())
        assertNull(bridge.expansion)
        bridge.onEnable(SNAPSHOT)
    }

    @Test
    @Tag("R-BRG-01")
    fun `without PlaceholderAPI the bridge does nothing`() {
        val registries = FakeRegistries()
        registries.placeholders.register(FakeValues(mapOf("count" to "5")))
        val bridge = PlaceholderApiBridge("test")
        bridge.onLoad(registries)
        assertNull(bridge.expansion)
        bridge.onEnable(SNAPSHOT)
        assertNull(registries.placeholderProviders.get(NamespacedId.of("placeholderapi")))
    }
}

private val SNAPSHOT: ContentSnapshot =
    object : ContentSnapshot {
        override val revision: Long = 1
    }
