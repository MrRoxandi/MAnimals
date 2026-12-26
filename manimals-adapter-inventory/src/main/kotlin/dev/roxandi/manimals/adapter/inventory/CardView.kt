package dev.roxandi.manimals.adapter.inventory

import dev.roxandi.manimals.api.MAnimals
import me.devnatan.inventoryframework.View
import me.devnatan.inventoryframework.ViewConfigBuilder
import me.devnatan.inventoryframework.context.OpenContext
import me.devnatan.inventoryframework.context.RenderContext
import me.devnatan.inventoryframework.context.SlotClickContext
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID

internal data class CardPage(
    val data: CardData,
    val layouts: Map<String, MenuLayout>,
    val menu: String,
    val page: Int = 0,
) {
    val layout: MenuLayout get() = layouts.getValue(menu)
    val lines: List<CardLine> get() = layout.section?.let(data::section).orEmpty()
}

internal class CardView(
    private val services: MAnimals,
    private val nextTick: (Player, () -> Unit) -> Unit,
    private val collection: (Player, UUID?) -> Boolean,
) : View() {
    override fun onInit(config: ViewConfigBuilder) {
        config.cancelInteractions()
    }

    override fun onOpen(open: OpenContext) {
        val page = open.initialData as CardPage
        val title = text(open.player, page.layout.title, page.data.name)
        open.modifyConfig().title(title).size(page.layout.rows * SLOTS_PER_ROW)
    }

    override fun onFirstRender(render: RenderContext) {
        val page = render.initialData as CardPage
        val layout = page.layout
        for ((slot, line) in layout.slots.zip(page.lines.drop(page.page * layout.slots.size))) {
            val icon = render.slot(slot, item(layout.dataItem, localize(render.player, line, services)))
            if (layout.section == "skins") icon.onClick { click -> changeSkin(click.player, page.data, line) }
        }
        layout.buttons.forEach { (slot, button) ->
            if (!page.data.visible(button.action.substringAfterLast('/'))) return@forEach
            if (button.action == "collection") return@forEach collectionButton(render, page.data, slot, button)
            if (button.action == "open:card/skins" && services.skins() == null) return@forEach
            if (button.action == "cosmetics") return@forEach equipmentButton(render, page.data, slot, button)
            val destination = destination(page, button.action)
            if (button.action in setOf("next", "previous") && destination == null) return@forEach
            val stack =
                item(
                    button.item,
                    text(render.player, button.title, page.data.name),
                    button.lore.map { text(render.player, it, page.data.name) },
                )
            render.slot(slot, stack).onClick { click -> apply(click, button.action, destination) }
        }
    }

    private fun equipmentButton(
        render: RenderContext,
        data: CardData,
        slot: Int,
        button: MenuButton,
    ) {
        val entity = data.entity ?: return
        if (services.cosmetics() == null) return
        val title = text(render.player, button.title, data.name)
        render.slot(slot, item(button.item, title)).onClick { click ->
            val player = click.player
            val current = player.openInventory.topInventory
            nextTick(player) {
                if (player.openInventory.topInventory == current && data.current(services, player)) {
                    EquipmentMenu(services, entity, title, data).open(player)
                }
            }
        }
    }

    private fun collectionButton(
        render: RenderContext,
        data: CardData,
        slot: Int,
        button: MenuButton,
    ) {
        val id = data.id ?: return
        val player = render.player
        if (data.owner != player.uniqueId || !player.hasPermission(MANAGE) ||
            services.companions()?.managed(id) != true
        ) {
            return
        }
        render.slot(slot, item(button.item, text(player, button.title, data.name))).onClick { click ->
            val view = click.player.openInventory.topInventory
            nextTick(player) {
                if (player.openInventory.topInventory == view && data.current(services, player)) collection(player, id)
            }
        }
    }

    private fun changeSkin(
        player: Player,
        data: CardData,
        line: CardLine,
    ) {
        val current = player.openInventory.topInventory
        nextTick(player) {
            if (player.openInventory.topInventory != current || !services.card().gui) return@nextTick
            val body = data.entity?.let(Bukkit::getEntity) ?: return@nextTick
            if (!Bukkit.isOwnedByCurrentRegion(body) || body.world != player.world) return@nextTick
            val animal = services.animals().get(body) ?: return@nextTick
            if (animal.id != data.id || !animal.profile.allows("card")) return@nextTick
            if (!data.current(services, player, change = true)) return@nextTick
            val skins = services.skins() ?: return@nextTick
            val reason = skins.set(animal, player, line.values["id"])
            val key = if (reason == null) "animals.skinned" else "animals.skin.$reason"
            player.sendMessage(localize(player, CardLine(key, mapOf("name" to data.name)), services))
            if (reason == null) player.closeInventory()
        }
    }

    private fun apply(
        click: SlotClickContext,
        action: String,
        destination: CardPage?,
    ) {
        val player = click.player
        val inventory = player.openInventory.topInventory
        if (action == "close" || destination != null) {
            nextTick(player) {
                if (player.openInventory.topInventory == inventory) {
                    if (destination == null || !services.card().gui || !destination.data.current(services, player)) {
                        click.closeForPlayer()
                    } else {
                        click.openForPlayer(CardView::class.java, destination)
                    }
                }
            }
        }
    }

    private fun destination(
        page: CardPage,
        action: String,
    ): CardPage? =
        when {
            action.startsWith("open:") -> {
                page.copy(menu = action.removePrefix("open:"), page = 0)
            }

            action == "previous" && page.page > 0 -> {
                page.copy(page = page.page - 1)
            }

            action == "next" && (page.page + 1) * page.layout.slots.size in 1 until page.lines.size -> {
                page.copy(page = page.page + 1)
            }

            else -> {
                null
            }
        }

    private fun text(
        player: Player,
        value: String,
        name: String,
    ): Component =
        if (value.startsWith('@')) {
            localize(player, CardLine(value.removePrefix("@"), mapOf("name" to name)), services)
        } else {
            mini.deserialize(value)
        }

    private fun item(
        material: Material,
        title: Component,
        lore: List<Component> = emptyList(),
    ): ItemStack =
        ItemStack(material).apply {
            editMeta { meta ->
                meta.itemName(title)
                meta.lore(lore)
            }
        }
}
