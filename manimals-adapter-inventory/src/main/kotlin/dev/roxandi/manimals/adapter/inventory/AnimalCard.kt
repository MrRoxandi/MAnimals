package dev.roxandi.manimals.adapter.inventory

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.CompanionEntry
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.GuiTab
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.Registries
import me.devnatan.inventoryframework.ViewFrame
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.plugin.Plugin
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ExecutionException

/** Animal card shared by the Inventory Framework and the chat formatter. */
@Suppress("TooManyFunctions")
public class AnimalCard(
    private val plugin: Plugin,
    private val services: MAnimals,
    private val async: (() -> Unit) -> Unit,
    private val nextTick: (Player, () -> Unit) -> Unit,
    private val log: (String) -> Unit,
) : AnimalModule,
    Listener {
    override val id: NamespacedId = NamespacedId.of("adapter/inventory")
    override val replaces: Set<NamespacedId> = setOf(NamespacedId.of("adapter/zmenu"))

    private lateinit var registries: Registries
    private var layouts = emptyMap<String, MenuLayout>()
    private var frame: ViewFrame? = null
    private val pending = mutableMapOf<UUID, Any>()
    private val equipment = EquipmentListener(nextTick)
    private val collection = CollectionListener()

    /** Use the host's normal starter permission and purchase-key checks. */
    public var claim: ((Player) -> Unit)? = null

    /** Returns the admission message key and delivers the final result while the view remains current. */
    public var order: ((Player, Animal, String, () -> Boolean) -> String)? = null

    /** Opens the session-scoped collection, or returns false for a text fallback. */
    public fun openCollection(player: Player): Boolean = collection(player, null)

    @Suppress("ReturnCount")
    private fun collection(
        player: Player,
        selected: UUID?,
    ): Boolean {
        if (!services.card().gui || !player.hasPermission(MANAGE)) return false
        val pets = services.companions() ?: return false
        val actor = services.identities()?.session(player.uniqueId) ?: return false
        pending.remove(player.uniqueId)
        CollectionMenu(services, player, actor, pets, this, nextTick).open(selected)
        return true
    }

    @Suppress("ReturnCount")
    internal fun inspect(
        player: Player,
        entry: CompanionEntry,
        actor: ActorSession,
    ) {
        val animal = services.animals().loaded(entry.id) ?: return
        val entity = services.control().body(animal)?.uniqueId ?: return
        val data = card(animal, player, Material.AIR, entity) ?: return
        val guarded = data.copy(actor = actor, entry = entry, permissions = data.permissions + MANAGE)
        if (guarded.current(services, player)) presentCard(player, guarded)
    }

    override fun onLoad(registries: Registries) {
        this.registries = registries
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        reloadMenus()
        plugin.server.pluginManager.registerEvents(this, plugin)
        plugin.server.pluginManager.registerEvents(equipment, plugin)
        plugin.server.pluginManager.registerEvents(collection, plugin)
    }

    override fun onReload(snapshot: ContentSnapshot) {
        pending.clear()
        reloadMenus()
    }

    override fun onDisable() {
        pending.clear()
        for (player in plugin.server.onlinePlayers.toList()) {
            if (!plugin.server.isOwnedByCurrentRegion(player)) continue
            val view = player.openInventory
            val holder = if (view.type == InventoryType.CHEST) view.topInventory.holder else null
            if (holder is CollectionMenu || holder is EquipmentMenu) player.closeInventory()
        }
        HandlerList.unregisterAll(this as Listener)
        HandlerList.unregisterAll(equipment)
        HandlerList.unregisterAll(collection)
        frame?.unregister()
        frame = null
    }

    private fun reloadMenus() {
        try {
            layouts = loadMenus(plugin.dataFolder)
        } catch (failure: IllegalArgumentException) {
            log("MAnimals menus: ${failure.message}")
        } catch (failure: IOException) {
            log("MAnimals menus: ${failure.message}")
        }
    }

    // Read the original hand before feeding can empty it and before the core cancels vanilla carrier clicks.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public fun clicked(event: PlayerInteractEntityEvent) {
        val player = event.player
        val item = player.inventory.itemInMainHand.type
        val settings = services.card()
        val enabled = settings.gui || settings.chat
        val cardItem = item.isAir || item == Material.SPYGLASS
        val deliberate = event.hand == EquipmentSlot.HAND && player.isSneaking
        if (!enabled || !deliberate || !cardItem) return
        val animal = services.animals().get(event.rightClicked)?.takeIf { it.profile.allows("card") } ?: return
        val actor = services.identities()?.session(player.uniqueId)
        if (actor?.allows(animal.id) != false) {
            card(animal, player, item, event.rightClicked.uniqueId)?.let { data ->
                request(player, animal.id, data.copy(actor = actor))
            }
        }
    }

    private fun card(
        animal: Animal,
        player: Player,
        item: Material,
        entity: UUID,
    ): CardData? {
        val owner = services.taming()?.owner(animal)
        val revision = owner?.let { services.ownerRevision(it, animal.id) ?: return null }
        val permissions = mutableSetOf<String>()
        if (item != Material.SPYGLASS && player.hasPermission(BREEDER)) permissions += BREEDER
        if (player.hasPermission(VET)) permissions += VET
        val exact = item == Material.SPYGLASS || BREEDER in permissions
        val species = services.species().get(animal.species)
        val skins = services.skins()?.takeIf { animal.profile.allows("skins") }?.available(animal, player)
        val lines =
            mapOf(
                "state" to stateLines(animal, player, permissions),
                "skins" to
                    skins
                        ?.let { ids ->
                            listOf(CardLine("gui.card.plain")) +
                                ids.sorted().map { id ->
                                    val key = species?.skins?.get(id)?.name
                                    val label = key?.let { services.texts().line(it, player) } ?: id
                                    CardLine("gui.card.skin", mapOf("id" to id, "value" to label))
                                }
                        }.orEmpty(),
                "genes" to geneLines(animal.genes, species?.genes.orEmpty(), animal.traits, exact),
            )
        val name = species?.name?.let { services.texts().line(it, player) } ?: animal.species.path
        return CardData(name, lines, entity, animal.profile, animal.id, permissions, owner, revision)
    }

    @EventHandler
    public fun quit(event: PlayerQuitEvent) {
        pending.remove(event.player.uniqueId)
    }

    private fun stateLines(
        animal: Animal,
        player: Player,
        permissions: MutableSet<String>,
    ): List<CardLine> =
        registries.guiTabs
            .all()
            .filter { tab -> tab.permission?.let(player::hasPermission) != false }
            .filter { tab ->
                when (tab.id.path) {
                    "state" -> animal.profile.allows("needs")
                    "diagnosis" -> animal.profile.allows("health")
                    else -> animal.profile.id == "legacy" || animal.profile.allows(tab.id.value)
                }
            }.sortedWith(compareBy<GuiTab> { it.slot }.thenBy { it.id.value })
            .flatMap { tab ->
                tab.permission?.let(permissions::add)
                val values = tab.values(animal)
                listOf(CardLine(tab.title)) + tab.lines.map { CardLine(it, values) }
            }

    private fun request(
        player: Player,
        animal: UUID,
        data: CardData,
    ) {
        val token = Any()
        val viewer = player.uniqueId
        val diagnoses = VET in data.permissions
        pending[viewer] = token
        val pedigree = services.pedigree()?.takeIf { data.visible("pedigree") || data.visible("journal") }
        if (pedigree == null) {
            nextTick(player) { present(player, viewer, token, data) }
            return
        }
        async {
            val stored =
                try {
                    val tree =
                        if (!data.visible("pedigree")) {
                            emptyMap()
                        } else {
                            pedigree.ancestors(animal, GENERATIONS) +
                                listOfNotNull(pedigree.parents(animal)?.let { animal to it })
                        }
                    data.copy(
                        lines =
                            data.lines +
                                mapOf(
                                    "pedigree" to pedigreeLines(animal, tree),
                                    "journal" to
                                        if (data.visible(
                                                "journal",
                                            )
                                        ) {
                                            journalLines(pedigree.journal(animal), diagnoses)
                                        } else {
                                            emptyList()
                                        },
                                ),
                    )
                } catch (failure: ExecutionException) {
                    log("MAnimals card: could not read pedigree/journal: ${failure.message}")
                    data
                }
            nextTick(player) { present(player, viewer, token, stored) }
        }
    }

    private fun present(
        player: Player,
        viewer: UUID,
        token: Any,
        data: CardData,
    ) {
        if (!pending.remove(viewer, token) || !player.isOnline) return
        if (!data.current(services, player)) return
        presentCard(player, data)
    }

    private fun presentCard(
        player: Player,
        data: CardData,
    ) {
        val settings = services.card()
        if (settings.gui && HOME in layouts) {
            val frame =
                frame ?: ViewFrame
                    .create(plugin)
                    .disableMetrics()
                    .with(CardView(services, nextTick, ::collection))
                    .register()
                    .also { frame = it }
            frame.open(CardView::class.java, player, CardPage(data, layouts, HOME))
        } else if (settings.chat || settings.gui) {
            player.sendMessage(localize(player, CardLine("gui.card.chat", mapOf("name" to data.name)), services))
            for (section in sections) {
                if (!data.visible(section)) continue
                player.sendMessage(localize(player, CardLine("gui.card.tab.$section"), services))
                data.section(section).forEach { player.sendMessage(localize(player, it, services)) }
            }
        }
    }
}

private const val BREEDER = "manimals.card.breeder"
private const val VET = "manimals.vet"

private fun MAnimals.ownerRevision(
    owner: UUID,
    id: UUID,
): Long? {
    val records = (ownership()?.ownedState(owner) as? OwnerRead.Ready)?.list.orEmpty()
    val record = records.find { it.entry.id == id && it.entry.owner == owner } ?: return null
    // The default Ownership.ownedState wraps legacy UUID entries as UNKNOWN, revision zero.
    val legacy = record.status == OwnerStatus.UNKNOWN && record.revision == 0L && companions()?.managed(id) != true
    return record.revision.takeIf { record.status == OwnerStatus.ACTIVE || legacy }
}

internal data class CardData(
    val name: String,
    val lines: Map<String, List<CardLine>>,
    val entity: UUID? = null,
    val profile: AnimalProfile = AnimalProfile.LEGACY,
    val id: UUID? = null,
    val permissions: Set<String> = emptySet(),
    val owner: UUID? = null,
    val revision: Long? = null,
    val actor: ActorSession? = null,
    val entry: CompanionEntry? = null,
) {
    private fun accessible(
        services: MAnimals,
        player: Player,
        animal: Animal?,
    ): Boolean {
        val body = animal?.let { services.control().body(it) }
        return body != null && body.uniqueId == entity && player.server.isOwnedByCurrentRegion(body) &&
            body.isValid && !body.isDead && body.world == player.world &&
            services.profiles()?.permits(profile, ProfileAction.CHANGE, body.location) == true &&
            player.canManage() &&
            (entry == null || actor?.allows(entry) == true)
    }

    private fun authorized(player: Player): Boolean =
        (actor == null || (actor.account == player.uniqueId && id != null && actor.allows(id))) &&
            permissions.all(player::hasPermission)

    fun target(
        services: MAnimals,
        player: Player,
        capability: String,
    ): Animal? {
        val body = entity?.let(player.server::getEntity) ?: return null
        val local = services.card().gui && player.server.isOwnedByCurrentRegion(body) && body.world == player.world
        return body
            .takeIf { local && current(services, player, change = true) }
            ?.let { services.animals().get(it) }
            ?.takeIf { it.id == id && it.profile.allows("card") && it.profile.allows(capability) }
            ?.takeIf { owner == null || services.ownership()?.can(it, player.uniqueId, AccessRights.MANAGE) == true }
    }

    fun current(
        services: MAnimals,
        player: Player,
        change: Boolean = false,
    ): Boolean {
        if (id == null) return true
        val live = services.animals().loaded(id)
        val guarded =
            entry != null || (change && (profile.id != "legacy" || services.companions()?.managed(id) == true))
        val local = !guarded || accessible(services, player, live)
        return local && authorized(player) &&
            services.companions()?.changing(id) != true &&
            (services.profiles() == null || live?.profile === profile) &&
            live?.let { services.taming()?.owner(it) } == owner &&
            (owner == null || services.ownerRevision(owner, id) == revision)
    }

    fun visible(section: String): Boolean =
        when (section) {
            "genes", "pedigree" -> profile.allows("genetics")
            "journal" -> profile.allows("health") || profile.allows("rp-documents")
            "skins", "cosmetics" -> profile.allows(section)
            else -> true
        }

    fun section(id: String): List<CardLine> =
        lines[id]?.ifEmpty { listOf(CardLine("gui.card.empty")) } ?: listOf(CardLine("gui.card.unavailable"))
}

internal val mini: MiniMessage = MiniMessage.miniMessage()

internal fun localize(
    player: Player,
    line: CardLine,
    services: MAnimals,
): Component {
    val values = line.values.mapValues { (_, value) -> mini.escapeTags(value.replace("\\", "\\\\")) }
    return mini.deserialize(services.texts().line(line.key, player, values))
}
