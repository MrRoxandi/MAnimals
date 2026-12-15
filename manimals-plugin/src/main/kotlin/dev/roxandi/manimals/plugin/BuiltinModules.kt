package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.adapter.zmenu.ZMenuCard
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.bridge.craftengine.CraftEngineBridge
import dev.roxandi.manimals.bridge.customcrops.CustomCropsBridge
import dev.roxandi.manimals.bridge.miniplaceholders.MiniPlaceholdersBridge
import dev.roxandi.manimals.bridge.placeholderapi.PlaceholderApiBridge
import dev.roxandi.manimals.bridge.realisticseasons.RealisticSeasonsBridge
import dev.roxandi.manimals.bridge.roseloot.RoseLootBridge
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.modules.health.HealthModule
import dev.roxandi.manimals.modules.reproduction.ReproductionModule
import org.bukkit.plugin.Plugin

internal fun reproductionModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule = ReproductionModule(core, plugin, core.scheduler::runAsync, core.scheduler::runOnEntityLater)

internal fun healthModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule = HealthModule(core, plugin, core.scheduler::runAsync, core.scheduler::runOnEntity, core::stallDirt)

/**
 * The modules the plugin carries. A bridge is added only when its plugin is installed and `bridges.<name>` of
 * `config.yml` is not false (R-BRG-01).
 */
internal fun builtinModules(
    hasPlugin: (String) -> Boolean,
    enabled: (String) -> Boolean,
    version: String = "",
): List<AnimalModule> =
    buildList {
        if (hasPlugin(CRAFT_ENGINE) && enabled(CRAFT_ENGINE_CONFIG)) add(CraftEngineBridge())
        if (hasPlugin(CUSTOM_CROPS) && enabled(CUSTOM_CROPS_CONFIG)) add(CustomCropsBridge())
        if (hasPlugin(ROSE_LOOT) && enabled(ROSE_LOOT_CONFIG)) add(RoseLootBridge())
        if (hasPlugin(REALISTIC_SEASONS) && enabled(REALISTIC_SEASONS_CONFIG)) add(RealisticSeasonsBridge())
        if (hasPlugin(PLACEHOLDER_API)) add(PlaceholderApiBridge(version))
        if (hasPlugin(MINI_PLACEHOLDERS)) add(MiniPlaceholdersBridge(version))
    }

/** The animal card of P2-08; zMenu is a required dependency, so the adapter is always there. */
internal fun cardModule(
    plugin: Plugin,
    services: MAnimals,
    log: (String) -> Unit = {},
): AnimalModule = ZMenuCard(plugin, services, log)

// The name of the plugin in `paper-plugin.yml` and the key of `bridges` in `config.yml`.
private const val CRAFT_ENGINE = "CraftEngine"
private const val CRAFT_ENGINE_CONFIG = "craftengine"
private const val CUSTOM_CROPS = "CustomCrops"
private const val CUSTOM_CROPS_CONFIG = "customcrops"
private const val ROSE_LOOT = "RoseLoot"
private const val ROSE_LOOT_CONFIG = "roseloot"
private const val REALISTIC_SEASONS = "RealisticSeasons"
private const val REALISTIC_SEASONS_CONFIG = "realisticseasons"
private const val PLACEHOLDER_API = "PlaceholderAPI"
private const val MINI_PLACEHOLDERS = "MiniPlaceholders"
