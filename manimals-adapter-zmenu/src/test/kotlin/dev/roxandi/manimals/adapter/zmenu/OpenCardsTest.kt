package dev.roxandi.manimals.adapter.zmenu

import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.Location
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import org.mockbukkit.mockbukkit.plugin.PluginMock

class OpenCardsTest {
    private lateinit var server: ServerMock
    private lateinit var plugin: PluginMock
    private lateinit var player: PlayerMock
    private lateinit var cards: OpenCards

    private val state =
        CardTab(
            id = NamespacedId.of("state"),
            slot = 10,
            permission = "manimals.card.state",
            title = "gui.card.tab.state",
            lines = listOf("gui.card.need.hunger", "gui.card.weight"),
            shown = mapOf("hunger" to "80", "weight" to "64"),
        )
    private val animal = CardAnimal(NamespacedId.of("cow"), needs = mapOf(NamespacedId.of("hunger") to 80.0))

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
        server.addSimpleWorld("world")
        plugin = MockBukkit.createMockPlugin("MAnimals")
        player = server.addPlayer()
        player.teleport(Location(server.getWorld("world"), 0.0, 5.0, 0.0))
        player.addAttachment(plugin, "manimals.card.state", true)
        cards = OpenCards(CardServices(), { listOf(state) })
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    @Test
    fun `nothing is shown before a card is open`() {
        assertNull(cards.value(player, "title"))
        assertNull(cards.value(player, "0_title"))
    }

    @Test
    fun `the title of the card and of a tab come from their lang keys`() {
        cards.opened(player, animal)
        assertEquals("gui.card.title|name=cow", cards.value(player, "title"))
        assertEquals("gui.card.tab.state", cards.value(player, "0_title"))
    }

    @Test
    fun `a line takes its key and the values of the tab`() {
        cards.opened(player, animal)
        assertEquals("gui.card.need.hunger|hunger=80;weight=64", cards.value(player, "0_0"))
        assertEquals("gui.card.weight|hunger=80;weight=64", cards.value(player, "0_1"))
        assertNull(cards.value(player, "0_2"), "a line that the tab does not have")
        assertNull(cards.value(player, "1_0"), "a tab that the card does not have")
        assertNull(cards.value(player, "nonsense"))
    }

    @Test
    fun `a tab of a permission is not shown to a player without it`() {
        cards.opened(player, animal)
        assertEquals("gui.card.need.hunger|hunger=80;weight=64", cards.value(player, "0_0"))

        val stranger = server.addPlayer()
        cards.opened(stranger, animal)
        assertNull(cards.value(stranger, "0_0"))
    }

    @Test
    fun `a card that was closed shows nothing`() {
        cards.opened(player, animal)
        cards.closed(player)
        assertNull(cards.value(player, "title"))
    }
}
