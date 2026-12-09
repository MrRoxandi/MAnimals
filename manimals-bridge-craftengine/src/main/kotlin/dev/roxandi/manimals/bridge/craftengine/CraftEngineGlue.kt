package dev.roxandi.manimals.bridge.craftengine

import net.momirealms.craftengine.bukkit.api.BukkitAdaptor
import net.momirealms.craftengine.bukkit.item.BukkitItem
import net.momirealms.craftengine.bukkit.item.BukkitItemManager
import net.momirealms.craftengine.core.item.Item
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack

/** The conversions between the values of CraftEngine and Bukkit; the static API of its Bukkit module is behind them. */
internal interface CraftEngineGlue {
    fun toStack(item: Item): ItemStack?

    fun idOf(stack: ItemStack): String?

    fun idOf(block: Block): String?
}

/**
 * The real API. The entry points of the Bukkit module are static and the published API jar refers to its shaded
 * libraries, which it does not ship, so this class cannot be reached from a unit test; it is excluded from coverage
 * in `gradle/coverage-thresholds.toml` and everything else of the bridge is tested.
 */
internal object BukkitCraftEngineGlue : CraftEngineGlue {
    override fun toStack(item: Item): ItemStack? = (item as? BukkitItem)?.bukkitItem

    override fun idOf(stack: ItemStack): String? = BukkitItemManager.instance().customId(stack)?.asString()

    override fun idOf(block: Block): String? =
        BukkitAdaptor
            .adapt(block)
            .takeIf { it.isCustom }
            ?.id()
            ?.asString()
}
