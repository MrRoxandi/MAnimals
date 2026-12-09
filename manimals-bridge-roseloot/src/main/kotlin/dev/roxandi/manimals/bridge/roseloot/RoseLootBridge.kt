package dev.roxandi.manimals.bridge.roseloot

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.providers.LootProvider

/**
 * The loot tables of RoseLoot, which a species names with `death_loot: roseloot:<table>`. The bridge is added to the
 * plugin only when RoseLoot is installed and `bridges.roseloot` is not false, so its API is never touched on a server
 * without the plugin; without it the own `drops:` of a species are used.
 */
public class RoseLootBridge(
    /** Builds the provider; a test passes its own, as no RoseLoot runs there. */
    private val provider: () -> LootProvider = { RoseLootProvider(BukkitRoseLootGlue) },
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("bridge/roseloot")

    override fun onLoad(registries: Registries) {
        registries.lootProviders.register(provider())
    }
}
