package dev.roxandi.manimals.bridge.worldguard

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.providers.ProtectionFlags

/**
 * The regions of WorldGuard. The bridge is added to the plugin only when WorldGuard is installed and
 * `bridges.worldguard` is not false, so its API is never touched on a server without the plugin; without it every
 * place allows everything and no flag exists (R-BRG-04).
 */
public class WorldGuardBridge internal constructor(
    // Made in `onLoad`: the glue touches the API of the plugin, which must not be loaded before the bridge is used.
    private val newGlue: () -> WorldGuardGlue,
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("bridge/worldguard")

    public constructor() : this({ BukkitWorldGuardGlue() })

    override fun onLoad(registries: Registries) {
        val glue = newGlue()
        glue.registerFlags(ProtectionFlags.ALL)
        registries.protectionProviders.register(WorldGuardProvider(glue))
    }
}
