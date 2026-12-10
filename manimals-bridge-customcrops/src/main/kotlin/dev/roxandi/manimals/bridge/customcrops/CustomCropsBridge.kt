package dev.roxandi.manimals.bridge.customcrops

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.providers.CropProvider

/**
 * The plantings of CustomCrops, which the content reaches with `@crop`, `eat_crop`, `fertilize` and `till` (R-BRG-05).
 * The bridge is added to the plugin only when CustomCrops is installed and `bridges.customcrops` is not false, so its
 * API is never touched on a server without the plugin; crops as food need no bridge and stay in the item tags.
 */
public class CustomCropsBridge(
    /** Builds the provider; a test passes its own, as no CustomCrops runs there. */
    private val provider: () -> CropProvider = { CustomCropsProvider(BukkitCustomCropsGlue) },
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("bridge/customcrops")

    override fun onLoad(registries: Registries) {
        registries.cropProviders.register(provider())
    }
}
