package dev.roxandi.manimals.bridge.craftengine

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.providers.ItemProvider
import net.momirealms.craftengine.bukkit.block.BukkitBlockManager
import net.momirealms.craftengine.bukkit.item.BukkitItemManager

/**
 * CraftEngine items, blocks and furniture, which the content writes as `craftengine:<id>`. The bridge is added to
 * the plugin only when CraftEngine is installed and `bridges.craftengine` is not false, so its API is never touched
 * on a server without the plugin.
 */
public class CraftEngineBridge(
    /** Builds the provider; a test passes its own, as no CraftEngine runs there. */
    private val provider: () -> ItemProvider = {
        CraftEngineItemProvider(BukkitItemManager.instance(), BukkitBlockManager.instance(), BukkitCraftEngineGlue)
    },
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("bridge/craftengine")

    override fun onLoad(registries: Registries) {
        registries.itemProviders.register(provider())
    }
}
