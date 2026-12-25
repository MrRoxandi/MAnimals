package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.adapter.inventory.AnimalCard
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.bridge.craftengine.CraftEngineBridge
import dev.roxandi.manimals.bridge.customcrops.CustomCropsBridge
import dev.roxandi.manimals.bridge.marriagemaster.MarriageMasterBridge
import dev.roxandi.manimals.bridge.miniplaceholders.MiniPlaceholdersBridge
import dev.roxandi.manimals.bridge.placeholderapi.PlaceholderApiBridge
import dev.roxandi.manimals.bridge.realisticseasons.RealisticSeasonsBridge
import dev.roxandi.manimals.bridge.roseloot.RoseLootBridge
import dev.roxandi.manimals.bridge.worldguard.WorldGuardBridge
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.scheduler.nearbyEntities
import dev.roxandi.manimals.modules.cosmetics.CosmeticsModule
import dev.roxandi.manimals.modules.health.HealthModule
import dev.roxandi.manimals.modules.ownership.OwnershipModule
import dev.roxandi.manimals.modules.pet.PetModule
import dev.roxandi.manimals.modules.reproduction.ReproductionModule
import dev.roxandi.manimals.modules.riding.RidingModule
import dev.roxandi.manimals.modules.rp.DocumentsModule
import dev.roxandi.manimals.modules.rp.InteractionModule
import dev.roxandi.manimals.modules.rp.MemoryModule
import dev.roxandi.manimals.modules.skins.SkinsModule
import dev.roxandi.manimals.modules.storage.StorageModule
import dev.roxandi.manimals.modules.taming.TamingModule
import org.bukkit.plugin.Plugin

internal fun reproductionModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule =
    ReproductionModule(
        core,
        plugin,
        core.scheduler::runAsync,
        core.scheduler::runOnEntityLater,
        core::onPreloaded,
        ::nearbyEntities,
    )

internal fun tamingModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule = TamingModule(core, plugin, plugin.dataFolder.toPath(), plugin.logger::warning)

internal fun appearanceModules(core: MAnimalsCore): List<AnimalModule> =
    listOf(CosmeticsModule(core), SkinsModule(core))

internal fun rpModules(
    plugin: Plugin,
    core: MAnimalsCore,
    enabled: Boolean,
): List<AnimalModule> {
    if (!enabled) return emptyList()
    return listOf(
        DocumentsModule(core, plugin, core::onAnimal, core.scheduler::runOnEntity),
        MemoryModule(core, plugin),
        InteractionModule(core, plugin, ::nearbyEntities),
    )
}

internal fun ridingModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule = RidingModule(core, plugin)

internal fun petModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule = PetModule(core, plugin, plugin.dataFolder.toPath(), plugin.logger::warning)

internal fun storageModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule = StorageModule(core, plugin)

internal fun ownershipModule(
    plugin: Plugin,
    core: MAnimalsCore,
    family: Boolean,
): AnimalModule =
    OwnershipModule(
        core,
        plugin,
        plugin.dataFolder.toPath(),
        plugin.logger::warning,
        core.scheduler::runAtRegion,
        core.scheduler::runOnEntity,
    ).also { ownership ->
        if (family) {
            plugin.server.pluginManager.getPlugin("MarriageMaster")?.let {
                ownership.addGroups(MarriageMasterBridge(it))
            }
        }
    }

internal fun healthModule(
    plugin: Plugin,
    core: MAnimalsCore,
    roleplay: Boolean,
): AnimalModule =
    HealthModule(
        core,
        plugin,
        core.scheduler::runAsync,
        core.scheduler::runOnEntity,
        core::stallDirt,
        ::nearbyEntities,
        roleplay,
    )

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
        if (hasPlugin(WORLD_GUARD) && enabled(WORLD_GUARD_CONFIG)) add(WorldGuardBridge())
        if (hasPlugin(REALISTIC_SEASONS) && enabled(REALISTIC_SEASONS_CONFIG)) add(RealisticSeasonsBridge())
        if (hasPlugin(PLACEHOLDER_API) && enabled("placeholderapi")) add(PlaceholderApiBridge(version))
        if (hasPlugin(MINI_PLACEHOLDERS) && enabled("miniplaceholders")) add(MiniPlaceholdersBridge(version))
    }

internal fun cardModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule =
    AnimalCard(plugin, core, core.scheduler::runAsync, { player, task ->
        core.scheduler.runOnEntityLater(player, 1, task)
    }, plugin.logger::warning)

// The name of the plugin in `paper-plugin.yml` and the key of `bridges` in `config.yml`.
private const val CRAFT_ENGINE = "CraftEngine"
private const val CRAFT_ENGINE_CONFIG = "craftengine"
private const val CUSTOM_CROPS = "CustomCrops"
private const val CUSTOM_CROPS_CONFIG = "customcrops"
private const val ROSE_LOOT = "RoseLoot"
private const val ROSE_LOOT_CONFIG = "roseloot"
private const val WORLD_GUARD = "WorldGuard"
private const val WORLD_GUARD_CONFIG = "worldguard"
private const val REALISTIC_SEASONS = "RealisticSeasons"
private const val REALISTIC_SEASONS_CONFIG = "realisticseasons"
private const val PLACEHOLDER_API = "PlaceholderAPI"
private const val MINI_PLACEHOLDERS = "MiniPlaceholders"
