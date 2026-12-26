package dev.roxandi.manimals.adapter.inventory

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.MAnimals
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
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

/** Icons are previews only. Recheck the real cursor and live animal after the cancelled inventory transaction. */
internal class EquipmentMenu(
    private val services: MAnimals,
    private val entity: UUID,
    title: Component,
    private val data: CardData,
) : InventoryHolder {
    private val view = Bukkit.createInventory(this, SLOTS_PER_ROW * 6, title)
    private var slots = emptyList<String>()

    override fun getInventory(): Inventory = view

    private fun target(player: Player): Animal? {
        val body = Bukkit.getEntity(entity) ?: return null
        val accessible = services.card().gui && Bukkit.isOwnedByCurrentRegion(body) && body.world == player.world
        return body
            .takeIf { accessible && data.current(services, player, change = true) }
            ?.let { services.animals().get(it) }
            ?.takeIf { it.id == data.id && it.profile.allows("card") && it.profile.allows("cosmetics") }
    }

    fun open(player: Player) {
        val animal = target(player) ?: return
        val spec = services.species().get(animal.species) ?: return
        slots =
            spec.cosmeticSlots.entries
                .sortedBy { it.value.order }
                .take(view.size)
                .map { it.key }
        if (slots.isEmpty()) {
            player.sendMessage(localize(player, CardLine("collection.visuals"), services))
        } else {
            refresh(animal)
            player.openInventory(view)
        }
    }

    private fun refresh(animal: Animal) {
        val worn = services.cosmetics()?.worn(animal) ?: return
        slots.forEachIndexed { index, slot ->
            val ids = worn[slot].orEmpty()
            val icon = ItemStack(if (ids.isEmpty()) Material.GRAY_STAINED_GLASS_PANE else Material.SADDLE)
            icon.editMeta { it.itemName(Component.text("$slot: ${ids.joinToString()}")) }
            view.setItem(index, icon)
        }
    }

    fun change(
        player: Player,
        index: Int,
        nextTick: (Player, () -> Unit) -> Unit,
    ) {
        val slot = slots.getOrNull(index) ?: return
        val before = player.itemOnCursor.clone()
        nextTick(player) {
            if (player.openInventory.topInventory != view || player.itemOnCursor != before) return@nextTick
            val animal = target(player) ?: return@nextTick
            val cosmetics = services.cosmetics() ?: return@nextTick
            if (before.type.isAir) {
                cosmetics.unequip(animal, player, slot)
            } else if (cosmetics.of(before)?.slot == slot) {
                val reason = cosmetics.equip(animal, player, before)
                if (reason == null) {
                    player.setItemOnCursor(before)
                } else {
                    val line = CardLine("animals.cosmetic.$reason", mapOf("name" to data.name))
                    player.sendMessage(localize(player, line, services))
                }
            } else {
                player.sendMessage(localize(player, CardLine("collection.equipment"), services))
            }
            refresh(animal)
        }
    }
}

internal class EquipmentListener(
    private val nextTick: (Player, () -> Unit) -> Unit,
) : Listener {
    @EventHandler(ignoreCancelled = true)
    fun equip(event: InventoryClickEvent) {
        val menu = event.view.topInventory.holder as? EquipmentMenu ?: return
        val ordinary = event.click == ClickType.LEFT || event.click == ClickType.RIGHT
        if (ordinary && event.clickedInventory == event.view.bottomInventory) return
        event.isCancelled = true
        if (ordinary) menu.change(event.whoClicked as Player, event.rawSlot, nextTick)
    }

    @EventHandler(ignoreCancelled = true)
    fun drag(event: InventoryDragEvent) {
        val menu = event.view.topInventory.holder as? EquipmentMenu ?: return
        event.isCancelled = true
        val slot = event.rawSlots.singleOrNull() ?: return
        menu.change(event.whoClicked as Player, slot, nextTick)
    }
}
