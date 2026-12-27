package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalBondChangeEvent
import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalOwnershipTransfer
import dev.roxandi.manimals.api.BondReasons
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin

/** Keeps existing cargo and seals consistent on servers that have switched roleplay off. */
public class RpCleanupModule(
    private val services: MAnimals,
    private val plugin: Plugin,
) : AnimalModule,
    Listener {
    override val id = NamespacedId.of("rp-cleanup")

    override fun onEnable(snapshot: ContentSnapshot) = plugin.server.pluginManager.registerEvents(this, plugin)

    override fun onDisable() = HandlerList.unregisterAll(this as Listener)

    @EventHandler
    public fun died(event: AnimalDeathEvent) {
        if (services.modules().get(NamespacedId.of("rp-interactions")) == null) Bags.drop(services.control(), event)
    }

    @EventHandler
    public fun transferred(event: AnimalOwnershipTransfer) = revoke(event.animal)

    @EventHandler
    public fun bond(event: AnimalBondChangeEvent) {
        when (event.reason) {
            BondReasons.TAMED, BondReasons.RELEASED, BondReasons.FLED -> revoke(event.animal)
        }
    }

    private fun revoke(animal: Animal) {
        val control = services.control()
        if (services.modules().get(PassportData.id) != null && control.allows(animal, "rp-documents")) return
        val passport =
            try {
                control.readData(animal, PassportData)
            } catch (_: IllegalArgumentException) {
                null
            } ?: return
        control.writeData(animal, PassportData, passport.copy(brand = services.taming()?.owner(animal), serial = null))
    }
}
