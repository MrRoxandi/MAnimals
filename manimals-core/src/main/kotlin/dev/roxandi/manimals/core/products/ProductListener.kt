package dev.roxandi.manimals.core.products

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.hasIndividual
import dev.roxandi.manimals.core.animal.isCarrier
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import org.bukkit.Material
import org.bukkit.entity.Cat
import org.bukkit.entity.Mob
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
        val animal = animals.get(event.rightClicked)
        if (animal == null) {
            if (event.rightClicked.hasIndividual) event.isCancelled = true
            return
        }
        // Otherwise a vanilla second-hand click can tame, milk or breed a restricted body.
        val managed = animal.profile.id != "legacy"
        if (event.hand != EquipmentSlot.HAND) {
            if (managed) event.isCancelled = true
            return
        }
        val item = event.player.inventory.itemInMainHand
        // A held RP lead takes precedence over mounting the same animal with an empty hand.
        val removing = managed && item.type.isAir && heldByPlayer(event, animal)
        if (!removing && offer(animal, event.player, item)) {
            event.isCancelled = true
        } else if (managed && !nativeLead(event, item, animal)) {
            event.isCancelled = true
            if (!event.rightClicked.isCarrier) {
                val args = mapOf("item" to item.type.key.toString())
                animals.emit(animal, BehaviorEvent("interact", args))
            }
        }
    }

    private fun heldByPlayer(
        event: PlayerInteractEntityEvent,
        animal: Individual,
    ): Boolean {
        val body = event.rightClicked as? Mob ?: return false
        return (body is Cat || animal.profile.allows("rp-interactions")) &&
            body.isLeashed && body.leashHolder === event.player
    }

    // RP owns attachment. Paper handles removal and its cancellable unleash event.
    private fun nativeLead(
        event: PlayerInteractEntityEvent,
        item: ItemStack,
        animal: Individual,
    ): Boolean {
        val body = event.rightClicked
        val player = event.player
        val type = item.type

        fun matches() =
            when {
                type.isAir -> heldByPlayer(event, animal)
                type == Material.LEAD -> body is Cat && !animal.profile.allows("rp-interactions") && !body.isLeashed
                else -> false
            }

        return matches() && animals.companionLifecycle?.nativeLead(animal, body, player) == true &&
            player.inventory.itemInMainHand.type == type && matches()
    }
}
