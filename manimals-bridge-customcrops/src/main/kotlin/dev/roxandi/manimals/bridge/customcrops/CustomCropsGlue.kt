package dev.roxandi.manimals.bridge.customcrops

import net.momirealms.customcrops.api.BukkitCustomCropsAPI
import net.momirealms.customcrops.api.CustomCropsAPI

/** The entry point of CustomCrops behind an interface, so that the provider is testable without the plugin. */
internal interface CustomCropsGlue {
    fun api(): CustomCropsAPI
}

/**
 * The real API. `BukkitCustomCropsAPI.get()` is static and reaches the plugin that is not there in a unit test, so
 * this class is excluded from coverage in `gradle/coverage-thresholds.toml`; everything else of the bridge is tested.
 */
internal object BukkitCustomCropsGlue : CustomCropsGlue {
    override fun api(): CustomCropsAPI = BukkitCustomCropsAPI.get()
}
