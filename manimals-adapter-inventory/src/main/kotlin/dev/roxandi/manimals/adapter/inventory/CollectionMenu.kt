package dev.roxandi.manimals.adapter.inventory

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.CompanionEntry
import dev.roxandi.manimals.api.CompanionRead
import dev.roxandi.manimals.api.CompanionResult
import dev.roxandi.manimals.api.CompanionStatus
import dev.roxandi.manimals.api.Companions
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerRecord
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RecallResult
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.CompletionStage

private const val PAGE_SIZE = 27
private const val STARTER_SLOT = 31
internal const val MANAGE = "manimals.animals"

internal fun Player.canManage(): Boolean =
    isOnline && isValid && !isDead && server.getPlayer(uniqueId) === this &&
        server.isOwnedByCurrentRegion(this) && hasPermission(MANAGE)

internal class CollectionListener : Listener {
    @EventHandler(ignoreCancelled = true)
    fun click(event: InventoryClickEvent) {
        val menu = event.view.topInventory.holder as? CollectionMenu ?: return
        event.isCancelled = true
        if (event.click == ClickType.LEFT && event.whoClicked === menu.player) menu.click(event.rawSlot)
    }

    @EventHandler(ignoreCancelled = true)
    fun drag(event: InventoryDragEvent) {
        if (event.view.topInventory.holder is CollectionMenu) event.isCancelled = true
    }
}

/** Each inventory is a request token. A closed or replaced view cannot receive a late SQL reply. */
@Suppress("MagicNumber", "TooManyFunctions")
internal class CollectionMenu(
    private val services: MAnimals,
    val player: Player,
    private val actor: ActorSession,
    private val pets: Companions,
    private val card: AnimalCard,
    private val nextTick: (Player, () -> Unit) -> Unit,
) : InventoryHolder {
    private val view = player.server.createInventory(this, 36, text("collection.title"))
    private val actions = mutableMapOf<Int, () -> Unit>()
    private var guard: () -> Boolean = { true }
    private var token = Any()

    override fun getInventory(): Inventory = view

    private fun text(
        key: String,
        vararg values: Pair<String, String>,
    ) = localize(player, CardLine(key, values.toMap()), services)

    private fun current(): Boolean =
        player.canManage() && player.uniqueId == actor.account &&
            player.openInventory.topInventory == view && services.card().gui &&
            services.companions() === pets && actor.current()

    private fun reset(newPage: Boolean = true) {
        if (newPage) token = Any()
        guard = { true }
        actions.clear()
        view.clear()
    }

    private fun button(
        slot: Int,
        item: Material,
        key: String,
        action: (() -> Unit)? = null,
    ) {
        val icon = ItemStack(item)
        icon.editMeta { it.itemName(text(key)) }
        view.setItem(slot, icon)
        if (action != null) actions[slot] = action
    }

    fun click(slot: Int) {
        val run = actions[slot] ?: return
        val request = token
        val valid = current() && guard() && (slot != STARTER_SLOT || player.hasPermission("manimals.starter"))
        actions.clear()
        nextTick(player) {
            if (request !== token || player.openInventory.topInventory != view) return@nextTick
            if (valid && current()) run() else player.closeInventory()
        }
    }

    fun open(selected: UUID?) {
        player.openInventory(view)
        if (current()) refresh(selected)
    }

    private fun refresh(
        selected: UUID? = null,
        result: CompanionResult? = null,
    ) {
        reset()
        button(13, Material.CLOCK, "animals.loading")
        val request = token
        actor.companions().whenComplete { read, failure ->
            nextTick(player) {
                if (request !== token || !current()) return@nextTick
                reset()
                if (failure != null || read !is CompanionRead.Ready) {
                    button(13, Material.BARRIER, "animals.unavailable") { refresh() }
                } else {
                    if (result != null) notify(result, read.entries)
                    val entry = read.entries.find { it.id == selected }
                    if (entry == null) list(read.entries, 0) else details(entry, record(entry))
                }
            }
        }
    }

    private fun record(entry: CompanionEntry): OwnerRecord? =
        (services.ownership()?.ownedState(actor.account) as? OwnerRead.Ready)
            ?.list
            ?.find { it.entry.owner == actor.account && it.entry.id == entry.id }

    private fun list(
        entries: List<CompanionEntry>,
        page: Int,
    ) {
        reset()
        if (entries.isEmpty()) button(13, Material.PAPER, "pets.empty")
        val offset = page * PAGE_SIZE
        entries.drop(offset).take(PAGE_SIZE).forEachIndexed { index, entry ->
            if (actor.allows(entry)) {
                val selected = record(entry)
                icon(index, entry, selected)
                actions[index] = { details(entry, selected) }
            } else {
                button(index, Material.BARRIER, "pets.stale") { refresh() }
            }
        }
        if (page > 0) button(27, Material.ARROW, "gui.card.previous") { list(entries, page - 1) }
        if (offset + PAGE_SIZE < entries.size) {
            button(35, Material.ARROW, "gui.card.next") { list(entries, page + 1) }
        }
        if (player.hasPermission("manimals.starter")) {
            button(STARTER_SLOT, Material.CAT_SPAWN_EGG, "collection.starter") {
                if (player.hasPermission("manimals.starter")) card.claim?.invoke(player)
                player.closeInventory()
            }
        }
    }

    private fun icon(
        slot: Int,
        entry: CompanionEntry,
        selected: OwnerRecord?,
    ) {
        val icon = ItemStack(Material.NAME_TAG)
        val species = entry.species.path
        val label =
            when (entry.species.value) {
                "manimals:cat", "manimals:pigeon" -> text(species.replaceFirstChar(Char::uppercase))
                else -> Component.text(species)
            }
        icon.editMeta {
            it.itemName(selected?.entry?.name?.let(Component::text) ?: label)
            it.lore(listOf(text("collection.${entry.status.name.lowercase()}"), Component.text(entry.id.toString())))
        }
        view.setItem(slot, icon)
    }

    private fun details(
        entry: CompanionEntry,
        selected: OwnerRecord?,
        newPage: Boolean = true,
    ) {
        reset(newPage)
        button(27, Material.ARROW, "gui.card.previous") { refresh() }
        if (!actor.allows(entry) || selected != record(entry)) {
            button(13, Material.BARRIER, "pets.stale")
            return
        }
        icon(4, entry, selected)
        button(35, Material.CLOCK, "collection.refresh") { refresh(entry.id) }
        if (selected == null || pets.changing(entry.id)) return
        if (entry.status == CompanionStatus.DISMISSED) {
            guard = { actor.allows(entry) && !pets.changing(entry.id) && selected == record(entry) }
            button(13, Material.ENDER_PEARL, "collection.activate") {
                if (guard()) report(pets.activate(player, entry.id)) else refresh()
            }
        } else if (entry.status == CompanionStatus.ACTIVE || entry.status == CompanionStatus.AT_HOME) {
            active(entry, selected)
        }
    }

    private fun permitted(animal: Animal): Boolean {
        val body = services.control().body(animal) ?: return false
        val local =
            player.server.isOwnedByCurrentRegion(body) && body.isValid && !body.isDead && body.world == player.world
        return local && animal.profile.allows("card") && animal.profile.allows("pet") &&
            services.profiles()?.permits(animal.profile, ProfileAction.CHANGE, body.location) == true &&
            services.ownership()?.can(animal, actor.account, AccessRights.MANAGE) == true &&
            services.control().body(animal) === body && services.control().profile(animal) === animal.profile
    }

    private fun live(
        entry: CompanionEntry,
        selected: OwnerRecord,
    ): Animal? {
        val animal = services.animals().loaded(entry.id) ?: return null
        return animal.takeIf {
            permitted(it) && it.id == entry.id && it.profile.id == entry.profile && it.species == entry.species &&
                selected.status == OwnerStatus.ACTIVE && selected == record(entry) &&
                services.taming()?.owner(it) == actor.account &&
                !pets.changing(entry.id) && actor.allows(entry) && current()
        }
    }

    private fun active(
        entry: CompanionEntry,
        selected: OwnerRecord,
    ) {
        val animal = live(entry, selected) ?: return button(13, Material.BARRIER, "pets.stale")
        val body = services.control().body(animal)

        fun valid(): Boolean =
            live(entry, selected)?.let {
                it.profile === animal.profile && services.control().body(it) === body
            } == true

        fun action(
            slot: Int,
            item: Material,
            key: String,
            run: () -> Unit,
        ) {
            button(slot, item, "collection.$key") {
                if (valid()) run() else refresh()
            }
        }
        guard = ::valid
        action(10, Material.ENDER_PEARL, "recall") { report(pets.recall(player, entry.id)) }
        action(11, Material.RED_BED, "sethome") { home(entry, true) }
        action(12, Material.SHEARS, "unsethome") { home(entry, false) }
        action(13, Material.NAME_TAG, "name") {
            player.closeInventory()
            player.sendMessage(text("collection.rename", "id" to entry.id.toString()))
        }
        action(14, Material.LEATHER, "card") { card.inspect(player, entry, actor) }
        action(16, Material.CHEST, "dismiss") { report(pets.dismiss(player, entry.id)) }
        val available = services.pet()?.available(animal, actor.account).orEmpty()
        available.take(9).forEachIndexed { index, order ->
            action(18 + index, Material.PAPER, order) {
                details(entry, selected, newPage = false)
                val request = token
                val commands = services.pet()?.available(animal, actor.account).orEmpty()
                if (order in commands && valid()) {
                    val reply =
                        card.order?.invoke(player, animal, order) { request === token && valid() } ?: "animals.off"
                    if (valid()) player.sendMessage(text(reply, "command" to order, "name" to entry.species.path))
                }
            }
        }
        button(30, Material.LEAD, "collection.equipment")
        button(32, Material.BOOK, "collection.missing")
    }

    private fun home(
        entry: CompanionEntry,
        set: Boolean,
    ) {
        val homes = services.homes()
        val changed = if (set) homes?.set(entry.id, player) else homes?.clear(entry.id, player)
        val key = if (set) "animals.sethome" else "animals.unsethome"
        if (current() && actor.allows(entry)) {
            player.sendMessage(text(if (changed == true) key else "animals.homeFailed", "name" to entry.species.path))
            refresh(entry.id)
        }
    }

    private fun report(stage: CompletionStage<CompanionResult>) {
        reset()
        val request = token
        button(13, Material.CLOCK, "collection.pending")
        stage.whenComplete { result, failure ->
            nextTick(player) {
                if (request !== token || !current()) return@nextTick
                if (failure != null || result == null) {
                    player.sendMessage(text("animals.unavailable"))
                }
                refresh(result = result)
            }
        }
    }

    private fun notify(
        result: CompanionResult,
        entries: List<CompanionEntry>,
    ) {
        val entry = entries.find { it.id == result.id } ?: return
        if (!actor.allows(entry) || record(entry) == null) return
        val key =
            when (val recall = result.recall) {
                null, RecallResult.RECALLED -> "pets.${result.outcome.name.lowercase()}"
                RecallResult.FAILED -> "animals.callFailed"
                else -> "animals.recall.${recall.name.lowercase()}"
            }
        player.sendMessage(text(key, "id" to entry.id.toString(), "name" to entry.id.toString()))
        if (key == "pets.unavailable") player.sendMessage(text("collection.visuals"))
    }
}
