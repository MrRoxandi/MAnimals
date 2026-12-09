package dev.roxandi.manimals.bridge.miniplaceholders

import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PlaceholderService
import dev.roxandi.manimals.testkit.FakeRegistries
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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

private val SNAPSHOT: ContentSnapshot =
    object : ContentSnapshot {
        override val revision: Long = 1
    }

class MiniPlaceholdersBridgeTest {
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
    fun `the expansion registers a tag for every key and the tag shows the value of the service`() {
        MockBukkit.createMockPlugin("MiniPlaceholders")
        val registries = FakeRegistries()
        val values = FakeValues(mapOf("count" to "5", "mount_mood" to "fear"))
        registries.placeholders.register(values)
        val bridge = MiniPlaceholdersBridge("test")
        bridge.onLoad(registries)

        val expansion = bridge.expansion ?: error("the expansion is built when the plugin is there")
        assertEquals("manimals", expansion.name())
        assertEquals("test", expansion.version())
        val player = server.addPlayer()
        KEYS.forEach { key ->
            assertTrue(expansion.hasAudiencePlaceholder(key), key)
            val resolved =
                MiniMessage
                    .miniMessage()
                    .deserialize("<x>", TagResolver.resolver("x", tag(values, player, key)))
            assertEquals(values.value(key, player).orEmpty(), plain(resolved))
        }
    }

    @Test
    @Tag("R-BRG-07")
    fun `the expansion is registered with the plugin and unregistered without it`() {
        MockBukkit.createMockPlugin("MiniPlaceholders")
        val registries = FakeRegistries()
        registries.placeholders.register(FakeValues(mapOf("count" to "5")))
        val bridge = MiniPlaceholdersBridge("test")
        bridge.onLoad(registries)
        val expansion = bridge.expansion ?: error("the expansion is built when the plugin is there")
        assertFalse(expansion.registered())
        bridge.onEnable(SNAPSHOT)
        assertTrue(expansion.registered())
        bridge.onDisable()
        assertFalse(expansion.registered())
        // The second disable has nothing to unregister.
        bridge.onDisable()
    }

    @Test
    @Tag("R-BRG-07")
    fun `a tag outside a player is empty`() {
        val service =
            object : PlaceholderService {
                override val id: NamespacedId = NamespacedId.of("core")

                override fun value(
                    key: String,
                    player: Player?,
                ): String? = player?.name
            }
        // No audience of a player: the tag is empty, not an error of the message.
        val tag = tag(service, Audience.empty(), "mount_mood")
        val resolved = MiniMessage.miniMessage().deserialize("<x>", TagResolver.resolver("x", tag))
        assertEquals("", plain(resolved))
    }

    @Test
    @Tag("R-BRG-01")
    fun `without MiniPlaceholders the bridge does nothing`() {
        val registries = FakeRegistries()
        registries.placeholders.register(FakeValues(mapOf("count" to "5")))
        val bridge = MiniPlaceholdersBridge("test")
        bridge.onLoad(registries)
        assertNull(bridge.expansion)
        bridge.onEnable(SNAPSHOT)
        bridge.onDisable()
    }

    @Test
    @Tag("R-BRG-01")
    fun `without a service of the core there is no expansion`() {
        MockBukkit.createMockPlugin("MiniPlaceholders")
        val bridge = MiniPlaceholdersBridge("test")
        bridge.onLoad(FakeRegistries())
        assertNull(bridge.expansion)
    }

    private fun plain(component: Component): String = PlainTextComponentSerializer.plainText().serialize(component)
}
