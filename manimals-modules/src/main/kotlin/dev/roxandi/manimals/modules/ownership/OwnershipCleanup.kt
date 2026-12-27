package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.api.AnimalBondChangeEvent
import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.BondReasons
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.modules.ownership.domain.OwnershipState
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener

/** Never carry old access grants across a change of owner while ownership is disabled. */
internal class OwnershipCleanup(
    private val services: MAnimals,
) : Listener {
    @EventHandler(priority = EventPriority.HIGHEST)
    fun tame(event: AnimalTameEvent) {
        if (event.method == "transfer") event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun bond(event: AnimalBondChangeEvent) {
        when (event.reason) {
            BondReasons.TAMED, BondReasons.FLED, BondReasons.RELEASED -> {
                services.control().writeData(event.animal, OwnershipData, OwnershipState())
                services.ownerIndex()?.remove(event.animal.id)
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun died(event: AnimalDeathEvent) {
        if (services.companions()?.managed(event.animal.id) == true) return
        services.ownerIndex()?.remove(event.animal.id)
    }
}
