package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PlaceholderService
import dev.roxandi.manimals.bridge.miniplaceholders.MiniPlaceholdersBridge
import dev.roxandi.manimals.bridge.placeholderapi.PlaceholderApiBridge
import dev.roxandi.manimals.testkit.FakeRegistries
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.pointer.Pointered
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.ParsingException
import net.kyori.adventure.text.minimessage.tag.resolver.ArgumentQueue
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import net.kyori.adventure.text.minimessage.Context as MiniContext
import net.kyori.adventure.text.minimessage.tag.Tag as MMTag

private class FakeValues(
    private val values: Map<String, String>,
) : PlaceholderService {
    override val id: NamespacedId = NamespacedId.of("core")

    override fun value(
        key: String,
        player: Player?,
    ): String? = values[key]
}

/** R-BRG-07: both bridges show one value, because both ask the one service of the core. */
class PlaceholderBridgesTest {
    private lateinit var server: ServerMock

    private val values = mapOf("count" to "12", "mount_stamina" to "", "mount_speed" to "2.5", "mount_mood" to "calm")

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
    fun `PlaceholderAPI and MiniPlaceholders give the same values`() {
        MockBukkit.createMockPlugin("PlaceholderAPI")
        MockBukkit.createMockPlugin("MiniPlaceholders")
        val registries = FakeRegistries()
        registries.placeholders.register(FakeValues(values))
        val api = PlaceholderApiBridge("test").also { it.onLoad(registries) }
        val mini = MiniPlaceholdersBridge("test").also { it.onLoad(registries) }
        val player = server.addPlayer()

        val expansion = api.expansion ?: error("no PlaceholderAPI expansion")
        values.keys.forEach { key ->
            val fromApi = expansion.onRequest(player, key)
            val fromMini = miniText(mini, player, key)
            assertEquals(fromApi, fromMini, key)
            assertEquals(values.getValue(key), fromApi, key)
        }
    }

    private fun miniText(
        bridge: MiniPlaceholdersBridge,
        player: Player,
        key: String,
    ): String {
        val expansion = bridge.expansion ?: error("no MiniPlaceholders expansion")
        val placeholder = expansion.audiencePlaceholderByName(key) ?: error("no placeholder $key")
        val tag = placeholder.resolve(placeholder.key(), NoArguments, TargetContext(player)) ?: error("no tag for $key")
        return textOf(TagResolver.resolver("x", tag))
    }

    private fun textOf(resolver: TagResolver): String =
        PlainTextComponentSerializer.plainText().serialize(MiniMessage.miniMessage().deserialize("<x>", resolver))
}

private object NoArguments : ArgumentQueue {
    override fun pop(): MMTag.Argument = error("the placeholders take no arguments")

    override fun popOr(defaultValue: String): MMTag.Argument = error("the placeholders take no arguments")

    override fun popOr(defaultValue: java.util.function.Supplier<String>): MMTag.Argument =
        error("the placeholders take no arguments")

    override fun peek(): MMTag.Argument = error("the placeholders take no arguments")

    override fun hasNext(): Boolean = false

    override fun reset() = Unit
}

private class TargetContext(
    private val target: Audience,
) : MiniContext {
    override fun target(): Pointered = target

    override fun targetOrThrow(): Pointered = target

    override fun <T : Pointered> targetAsType(type: Class<T>): T = type.cast(target)

    override fun deserialize(message: String): Component = error("not used")

    override fun deserialize(
        message: String,
        resolver: TagResolver,
    ): Component = error("not used")

    override fun deserialize(
        message: String,
        vararg resolvers: TagResolver,
    ): Component = error("not used")

    override fun newException(message: String): ParsingException = error("not used")

    override fun newException(
        message: String,
        queue: ArgumentQueue,
    ): ParsingException = error("not used")

    override fun newException(
        message: String,
        cause: Throwable?,
        queue: ArgumentQueue,
    ): ParsingException = error("not used")

    override fun emitVirtuals(): Boolean = error("not used")
}
