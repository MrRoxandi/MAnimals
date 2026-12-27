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
import dev.roxandi.manimals.core.command.submitOrder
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
import dev.roxandi.manimals.modules.rp.RpCleanupModule
import dev.roxandi.manimals.modules.skins.SkinsModule
import dev.roxandi.manimals.modules.storage.StorageModule
import dev.roxandi.manimals.modules.taming.TamingModule
import net.kyori.adventure.text.minimessage.MiniMessage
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
        canImprint = { owner -> (core.ownership() as? OwnershipModule)?.canImprint(owner) == true },
    )

internal fun tamingModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule =
    TamingModule(core, plugin, plugin.dataFolder.toPath(), plugin.logger::warning).also { module ->
        core.onHandFeed = { animal, player -> if (core.taming() === module) module.interruptBreaking(animal, player) }
        core.onTreat = { animal, player -> if (core.taming() === module) module.accept(animal, player) }
    }

internal fun appearanceModules(core: MAnimalsCore): List<AnimalModule> =
    listOf(CosmeticsModule(core), SkinsModule(core))

internal fun rpModules(
    plugin: Plugin,
    core: MAnimalsCore,
): List<AnimalModule> =
    listOf(
        RpCleanupModule(core, plugin),
        MemoryModule(core, plugin, scarsEnabled = core.moduleFiles.enabled("scars")),
        InteractionModule(
            core,
            plugin,
            ::nearbyEntities,
            enabled = core.moduleFiles::enabled,
            feed = core::feedFromHand,
        ),
        // Explicit gestures claim ordinary paper before the passport fallback can reissue a seal.
        DocumentsModule(core, plugin, core::onAnimal, core.scheduler::runOnEntity),
    )

internal fun ridingModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule = RidingModule(core, plugin)

internal fun petModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule =
    PetModule(
        core,
        plugin,
        plugin.dataFolder.toPath(),
        plugin.logger::warning,
        runAsync = core.scheduler::runAsync,
        onAnimal = core::onAnimal,
    )

internal fun storageModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule =
    StorageModule(
        core,
        plugin,
        spawn = core::spawnStored,
        runAsync = core.scheduler::runAsync,
        schedule = core.scheduler::runAtRegion,
    )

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
        core.scheduler::runAsync,
        core::isFood,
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
    professions: Boolean,
): AnimalModule =
    HealthModule(
        core,
        plugin,
        core.scheduler::runAsync,
        core.scheduler::runOnEntity,
        core::stallDirt,
        ::nearbyEntities,
        professions,
    )

/** A bridge requires both an installed plugin and an enabled module. */
internal fun builtinModules(
    hasPlugin: (String) -> Boolean,
    enabled: (String) -> Boolean,
    version: String = "",
): List<AnimalModule> =
    buildList {
        fun active(name: String) = hasPlugin(name) && enabled(name.lowercase())
        if (active(CRAFT_ENGINE)) add(CraftEngineBridge())
        if (active(CUSTOM_CROPS)) add(CustomCropsBridge())
        if (active(ROSE_LOOT)) add(RoseLootBridge())
        if (active(WORLD_GUARD)) add(WorldGuardBridge())
        if (active(REALISTIC_SEASONS)) add(RealisticSeasonsBridge())
        if (active(PLACEHOLDER_API)) add(PlaceholderApiBridge(version))
        if (active(MINI_PLACEHOLDERS)) add(MiniPlaceholdersBridge(version))
    }

internal fun cardModule(
    plugin: Plugin,
    core: MAnimalsCore,
): AnimalModule =
    AnimalCard(plugin, core, core.scheduler::runAsync, { player, task ->
        core.scheduler.runOnEntityLater(player, 1, task)
    }, plugin.logger::warning).also { card ->
        card.order = core::submitOrder
        card.claim = { player ->
            commands(core, plugin.server).animals(player, listOf("starter")).forEach {
                player.sendMessage(MiniMessage.miniMessage().deserialize(it))
            }
        }
    }

private const val CRAFT_ENGINE = "CraftEngine"
private const val CUSTOM_CROPS = "CustomCrops"
private const val ROSE_LOOT = "RoseLoot"
private const val WORLD_GUARD = "WorldGuard"
private const val REALISTIC_SEASONS = "RealisticSeasons"
private const val PLACEHOLDER_API = "PlaceholderAPI"
private const val MINI_PLACEHOLDERS = "MiniPlaceholders"
