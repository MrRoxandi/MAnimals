package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.core.animal.isCarrier
import dev.roxandi.manimals.core.feeding.Feeding
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.weather.LightningStrikeEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack

/** Tells the behaviors what happened to their animals, and feeds them from a hand. */
public class BehaviorListener(
    private val behaviors: Behaviors,
    private val feeding: Feeding,
) : Listener {
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun damaged(event: EntityDamageEvent) {
        if (event.finalDamage <= 0) return
        val damager = (event as? EntityDamageByEntityEvent)?.damager
        // Who shot is the one to run from, not the arrow.
        val attacker = (damager as? Projectile)?.shooter as? Entity ?: damager
        val by =
            when (attacker) {
                null -> "environment"
                is Player -> "player"
                else -> attacker.type.key.key
            }
        behaviors.hurt(event.entity, attacker, by)
    }

    /**
     * R-PRD-01: a click with food feeds the animal. The handler runs before vanilla, so a cow is not bred by wheat;
     * a carrier body is cancelled by [dev.roxandi.manimals.core.animal.BodyListener] and still gets fed.
     */
    @EventHandler(priority = EventPriority.HIGH)
    @Suppress("ReturnCount")
    public fun feeding(event: PlayerInteractEntityEvent) {
        if (event.hand != EquipmentSlot.HAND) return
        if (event.isCancelled && !event.rightClicked.isCarrier) return
        val stack = event.player.inventory.itemInMainHand
        if (!feeding.feed(event.rightClicked, stack, event.player.uniqueId)) return
        event.isCancelled = true
        if (event.player.gameMode != GameMode.CREATIVE) take(event.player, stack)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public fun interacted(event: PlayerInteractEntityEvent) {
        // A click on a carrier is cancelled so that it is not a pig to the player; it still reaches the animal.
        if (event.isCancelled && !event.rightClicked.isCarrier) return
        if (event.hand != EquipmentSlot.HAND) return
        val item =
            event.player.inventory.itemInMainHand.type.key
                .toString()
        behaviors.raise(event.rightClicked, BehaviorEvent("interact", mapOf("item" to item)))
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun lightning(event: LightningStrikeEvent) {
        val at = event.lightning.location
        behaviors.thunder(at.world.uid, at.x, at.z)
    }

    // One item of the hand goes into the animal.
    private fun take(
        player: Player,
        stack: ItemStack,
    ) {
        stack.amount -= 1
        if (stack.amount <= 0) player.inventory.setItemInMainHand(ItemStack(Material.AIR))
    }
}
