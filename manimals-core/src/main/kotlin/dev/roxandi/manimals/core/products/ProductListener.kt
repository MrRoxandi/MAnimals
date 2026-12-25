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
    // Registered after feeding and before the LOW cancellation of vanilla carrier clicks.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    fun carrier(event: PlayerInteractEntityEvent) {
        if (event.rightClicked.isCarrier) acted(event)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun acted(event: PlayerInteractEntityEvent) {
        if (event.hand != EquipmentSlot.HAND) return
        val animal = animals.get(event.rightClicked) ?: return
        val item = event.player.inventory.itemInMainHand
        if (offer(animal, event.player, item)) event.isCancelled = true
    }
}
