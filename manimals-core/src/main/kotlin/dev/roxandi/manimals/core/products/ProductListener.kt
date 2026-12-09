package dev.roxandi.manimals.core.products

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.isCarrier
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack

/**
 * R-PRD-03: a right click on an animal with a tool, such as a bucket or shears, is offered to the modules after the
 * feeding has had it; the module that gives the product cancels the click.
 */
internal class ProductListener(
    private val animals: AnimalBinder,
    private val offer: (Animal, Player, ItemStack) -> Boolean,
) : Listener {
    @EventHandler(priority = EventPriority.HIGH)
    @Suppress("ReturnCount")
    fun acted(event: PlayerInteractEntityEvent) {
        if (event.hand != EquipmentSlot.HAND) return
        if (event.isCancelled && !event.rightClicked.isCarrier) return
        val animal = animals.get(event.rightClicked) ?: return
        val item = event.player.inventory.itemInMainHand
        if (item.type.isAir) return
        if (offer(animal, event.player, item)) event.isCancelled = true
    }
}
