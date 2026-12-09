package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.core.animal.isCarrier
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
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

/** Tells the behaviors what happened to their animals. */
public class BehaviorListener(
    private val behaviors: Behaviors,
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
}
