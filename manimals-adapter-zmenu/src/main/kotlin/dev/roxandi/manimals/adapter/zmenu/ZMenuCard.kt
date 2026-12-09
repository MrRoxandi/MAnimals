package dev.roxandi.manimals.adapter.zmenu

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.GuiTab
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import fr.maxlego08.menu.api.placeholder.LocalPlaceholder
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin

/** The id of the adapter and the prefix of the placeholders it answers for zMenu. */
private val ADAPTER_ID: NamespacedId = NamespacedId.of("adapter/zmenu")
private const val PLACEHOLDER_PREFIX = "manimals_"

/**
 * The animal card of P2-08 on zMenu. The card is built from the [GuiTab]s the modules registered, one button per tab,
 * and opens on Shift+right-click of an animal.
 *
 * Feeding (P2-03) goes first: a click with an item in the main hand belongs to the item, so the card opens only with
 * an empty hand. A click with food therefore feeds and never opens the card, and a Shift+click with nothing in hand
 * opens the card and feeds nothing.
 */
public class ZMenuCard(
    private val plugin: Plugin,
    private val services: MAnimals,
    private val log: (String) -> Unit = {},
    private val menus: () -> CardMenu = { ZMenuMenus(plugin, log) },
) : AnimalModule,
    Listener {
    override val id: NamespacedId get() = ADAPTER_ID

    private var registries: Registries? = null

    private var menu: CardMenu? = null

    private var cards: OpenCards? = null

    /** The tabs of the card, in the order of its buttons. */
    internal fun tabs(): List<GuiTab> = sortedTabs(registries?.guiTabs?.all().orEmpty())

    override fun onLoad(registries: Registries) {
        this.registries = registries
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        val cards = OpenCards(services, ::tabs)
        this.cards = cards
        LocalPlaceholder.getInstance().register(PLACEHOLDER_PREFIX) { player, token ->
            player.player?.let { online -> cards.value(online, token) }
        }
        val menu = menus()
        this.menu = menu
        if (!menu.install(cardYaml(tabs()))) {
            log("MAnimals: the animal card is not available; the rest of the plugin works")
        }
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onDisable() {
        menu?.uninstall()
        cards = null
        menu = null
    }

    /** R-CARD-01: Shift+right-click with an empty hand opens the card of the animal. */
    @EventHandler(priority = EventPriority.MONITOR)
    public fun clicked(event: PlayerInteractEntityEvent) {
        val player = event.player
        val opens =
            event.hand == EquipmentSlot.HAND &&
                services.card().gui &&
                player.isSneaking &&
                // An item in the hand is the business of feeding (P2-03) and of the interaction of the animal.
                player.inventory.itemInMainHand.type.isAir
        val animal = if (opens) services.animals().get(event.rightClicked) else null
        if (animal != null) {
            cards?.opened(player, animal)
            menu?.open(player)
        }
    }
}
