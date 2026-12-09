package dev.roxandi.manimals.adapter.zmenu

import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.testkit.FakeRegistries
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock
import org.mockbukkit.mockbukkit.plugin.PluginMock

private val CAMEL = NamespacedId.of("camel")

private object EmptySnapshot : ContentSnapshot {
    override val revision: Long = 1
}

private class RecordingMenu : CardMenu {
    var installed: String? = null
    var uninstalled = false
    val opened = mutableListOf<Player>()

    override fun install(yaml: String): Boolean {
        installed = yaml
        return true
    }

    override fun open(player: Player) {
        opened += player
    }

    override fun uninstall() {
        uninstalled = true
    }
}

/**
 * The card of P2-08: it opens on Shift+right-click with an empty hand, feeding wins over it, and the tabs of the
 * modules become the buttons of the zMenu inventory.
 */
class ZMenuCardTest {
    private lateinit var server: ServerMock
    private lateinit var plugin: PluginMock
    private lateinit var player: PlayerMock
    private lateinit var body: Entity
    private lateinit var registries: FakeRegistries
    private lateinit var menu: RecordingMenu
    private val animal = CardAnimal(CAMEL)

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
        val world = server.addSimpleWorld("world")
        plugin = MockBukkit.createMockPlugin("MAnimals")
        player = server.addPlayer()
        player.teleport(Location(world, 0.0, 5.0, 0.0))
        body = world.spawnEntity(Location(world, 1.0, 5.0, 0.0), EntityType.CAMEL)
        registries = FakeRegistries()
        registries.guiTabs.register(
            CardTab(
                id = NamespacedId.of("state"),
                slot = 10,
                permission = "manimals.card.state",
                lines = listOf("gui.card.need.hunger"),
            ),
        )
        menu = RecordingMenu()
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun card(settings: CardSettings = CardSettings()): ZMenuCard {
        val services = CardServices(animalsById = mapOf(body.uniqueId to animal), cardSettings = settings)
        return ZMenuCard(plugin, services, {}, { menu }).also {
            it.onLoad(registries)
            it.onEnable(EmptySnapshot)
        }
    }

    @Test
    fun `the card is installed from the tabs of the modules`() {
        card()
        val yaml = checkNotNull(menu.installed)
        assertTrue("slot: 10" in yaml, yaml)
        assertTrue("permission: \"manimals.card.state\"" in yaml, yaml)
        assertTrue("gui.card.need.hunger" !in yaml, "the card carries the lang key as a placeholder: $yaml")
        assertTrue("%zmenu_manimals_0_0%" in yaml, yaml)
    }

    @Test
    fun `shift right click with an empty hand opens the card`() {
        card()
        player.isSneaking = true
        click()

        assertEquals(listOf(player), menu.opened)
    }

    @Test
    fun `a click without sneaking does nothing`() {
        card()
        click()

        assertTrue(menu.opened.isEmpty())
    }

    @Test
    fun `a shift click with food in hand belongs to feeding and does not open the card`() {
        card()
        player.isSneaking = true
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT))
        click()

        assertTrue(menu.opened.isEmpty())
        assertEquals(1, player.inventory.itemInMainHand.amount)
    }

    @Test
    fun `a shift click on something that is not an animal does nothing`() {
        card()
        player.isSneaking = true
        val other = server.addPlayer()
        server.pluginManager.callEvent(PlayerInteractEntityEvent(player, other, EquipmentSlot.HAND))

        assertTrue(menu.opened.isEmpty())
    }

    @Test
    fun `the card does not open when it is turned off in the config`() {
        card(CardSettings(gui = false))
        player.isSneaking = true
        click()

        assertTrue(menu.opened.isEmpty())
    }

    @Test
    fun `the off hand does not open the card`() {
        card()
        player.isSneaking = true
        server.pluginManager.callEvent(PlayerInteractEntityEvent(player, body, EquipmentSlot.OFF_HAND))

        assertTrue(menu.opened.isEmpty())
    }

    @Test
    fun `stopping the plugin takes the card of zMenu away`() {
        val card = card()
        card.onDisable()

        assertTrue(menu.uninstalled)
    }

    @Test
    fun `a card that zMenu does not take is reported and the plugin still works`() {
        val logs = mutableListOf<String>()
        val failing =
            object : CardMenu {
                override fun install(yaml: String): Boolean = false

                override fun open(player: Player) = Unit

                override fun uninstall() = Unit
            }
        val services = CardServices(animalsById = mapOf(body.uniqueId to animal))
        val card = ZMenuCard(plugin, services, logs::add) { failing }
        card.onLoad(registries)
        card.onEnable(EmptySnapshot)
        player.isSneaking = true
        click()

        assertTrue(logs.any { "not available" in it }, logs.toString())
    }

    private fun click() {
        server.pluginManager.callEvent(PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND))
    }
}
