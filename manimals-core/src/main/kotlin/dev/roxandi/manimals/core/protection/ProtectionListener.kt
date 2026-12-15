package dev.roxandi.manimals.core.protection

import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason
import org.bukkit.event.entity.EntityDamageByEntityEvent

/**
 * R-BRG-04: the flags `manimals-damage` and `manimals-wild-spawn` of the regions. Without a protection provider
 * nothing is looked at and nothing is cancelled.
 */
internal class ProtectionListener(
    private val provider: () -> ProtectionProvider?,
    private val isAnimal: (Entity) -> Boolean,
    private val species: () -> Collection<CompiledSpecies>,
) : Listener {
    /** A player may not hurt an animal where `manimals-damage` is denied. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun damaged(event: EntityDamageByEntityEvent) {
        val guard = provider() ?: return
        val player = event.damager as? Player ?: (event.damager as? Projectile)?.shooter as? Player ?: return
        if (isAnimal(event.entity) && !guard.allowed(ProtectionFlags.DAMAGE, event.entity.location, player)) {
            event.isCancelled = true
        }
    }

    /** A wild animal of a species does not spawn where `manimals-wild-spawn` is denied. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun spawned(event: CreatureSpawnEvent) {
        val guard = provider() ?: return
        val ours =
            event.spawnReason in WILD && species().any { (it.body as? BodySpec.Vanilla)?.type == event.entityType }
        if (ours && !guard.allowed(ProtectionFlags.WILD_SPAWN, event.location)) event.isCancelled = true
    }

    private companion object {
        val WILD = setOf(SpawnReason.NATURAL)
    }
}
