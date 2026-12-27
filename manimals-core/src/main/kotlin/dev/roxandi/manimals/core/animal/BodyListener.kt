package dev.roxandi.manimals.core.animal

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent
import dev.roxandi.manimals.api.DematerializationCause
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.EntityPortalEvent
import org.bukkit.event.entity.EntityTeleportEvent
import org.bukkit.event.entity.EntityTransformEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.world.EntitiesUnloadEvent

/** Follows the bodies of animals through the world, and keeps vanilla from using them as something else. */
internal class BodyListener(
    private val binder: AnimalBinder,
    /** The death of an animal, when the plugin runs it; without one the old carrier rule is all there is. */
    private val deaths: DeathHandler? = null,
) : Listener {
    @EventHandler
    public fun added(event: EntityAddToWorldEvent) {
        binder.bind(event.entity)
    }

    /** Runs before the entities of a chunk are written to disk, so this save is the one that stays. */
    @EventHandler
    public fun unloading(event: EntitiesUnloadEvent) {
        event.entities.forEach(binder::release)
    }

    @EventHandler
    public fun removed(event: EntityRemoveFromWorldEvent) {
        binder.release(event.entity, DematerializationCause.REMOVE)
    }

    // Another world gets a copy of the body that is made before the old one is removed, so the animal is saved first.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun teleporting(event: EntityTeleportEvent) {
        binder.save(event.entity)
    }

    // A portal has a handler list of its own.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun portaling(event: EntityPortalEvent) {
        binder.save(event.entity)
    }

    // TODO(Q-89): a transformed entity is a new one without the animal, so a body does not transform.
    @EventHandler(ignoreCancelled = true)
    public fun transforming(event: EntityTransformEvent) {
        if (event.entity.hasIndividual) event.isCancelled = true
    }

    // TODO(Q-87): a carrier is not a pig to players: no saddle, food or lead, and no pork.
    @EventHandler(priority = EventPriority.LOW)
    public fun interacting(event: PlayerInteractEntityEvent) {
        binder.protect(event.rightClicked)
        if (event.rightClicked.isCarrier) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun targeted(event: PlayerInteractAtEntityEvent) = binder.protect(event.rightClicked)

    private val pending = java.util.concurrent.ConcurrentHashMap<EntityDeathEvent, () -> Unit>()

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun damaged(event: EntityDamageEvent) {
        binder.protect(event.entity)
        if (!binder.canHarm(event.entity) || event.damageSource.causingEntity?.let(binder::canHarm) == false) {
            event.isCancelled = true
        }
    }

    // A later HIGHEST listener may reverse cancellation. Prepare cleanup either way, leaving cancelled drops alone.
    @EventHandler(priority = EventPriority.HIGHEST)
    public fun died(event: EntityDeathEvent) {
        deaths?.prepare(event)?.let { pending[event] = it }
        if (event.isCancelled || !event.entity.isCarrier) return
        event.drops.clear()
        event.droppedExp = 0
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public fun finalized(event: EntityDeathEvent) {
        val finish = pending.remove(event) ?: return
        if (!event.isCancelled) finish()
    }
}
