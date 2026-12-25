package dev.roxandi.manimals.core.stations

import dev.roxandi.manimals.api.StationUse
import org.bukkit.Material
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.CauldronLevelChangeEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot

/**
 * Keeps the index in step with block events (R-STN-01) and lets a tool clean a stall (R-STN-03).
 */
internal class StationListener(
    private val stations: Stations,
    private val settings: () -> StationSettings,
) : Listener {
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun placed(event: BlockPlaceEvent) {
        stations.placed(event.blockPlaced)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun broken(event: BlockBreakEvent) {
        stations.broken(event.block)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun cauldronChanged(event: CauldronLevelChangeEvent) {
        stations.cauldronChanged(event.block, event.newState.type)
    }

    @EventHandler
    @Suppress("ReturnCount")
    public fun cleaned(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.hand != EquipmentSlot.HAND) return
        val block = event.clickedBlock ?: return
        val station = stations.stationAt(block) ?: return
        if (station.use != StationUse.HOME) return
        val item = event.item?.type ?: return
        if (!cleans(item)) return
        if (stations.clean(station)) event.isCancelled = true
    }

    private fun cleans(item: Material): Boolean = item.key.toString() in settings().cleaningItems
}
