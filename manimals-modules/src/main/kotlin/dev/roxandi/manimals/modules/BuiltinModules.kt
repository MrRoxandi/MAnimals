package dev.roxandi.manimals.modules

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.modules.emotions.EmotionsModule
import dev.roxandi.manimals.modules.genetics.GeneticsModule
import dev.roxandi.manimals.modules.herd.HerdModule
import dev.roxandi.manimals.modules.needs.NeedsModule
import dev.roxandi.manimals.modules.ownership.OwnershipCleanup
import dev.roxandi.manimals.modules.ownership.OwnershipData
import dev.roxandi.manimals.modules.personality.PersonalityModule
import dev.roxandi.manimals.modules.products.ProductsModule
import dev.roxandi.manimals.modules.reproduction.EggProtection
import dev.roxandi.manimals.modules.stations.StationsModule
import dev.roxandi.manimals.modules.taming.TamingData
import org.bukkit.plugin.Plugin
import java.nio.file.Path

/**
 * The built-in modules, in load order. They are written against the API like an addon: the plugin gives them the
 * running services and its data folder, and never their classes to the core.
 */
public object BuiltinModules {
    public fun protectDisabled(
        services: MAnimals,
        plugin: Plugin,
    ) {
        val manager = plugin.server.pluginManager
        if (services.ownership() == null) manager.registerEvents(OwnershipCleanup(services), plugin)
        if (services.reproduction() == null) manager.registerEvents(EggProtection(), plugin)
    }

    /** Every built-in module of this version. */
    public fun modules(
        services: MAnimals,
        dataFolder: Path,
        log: (String) -> Unit = {},
    ): List<AnimalModule> =
        listOf(
            CompanionData,
            PersonalityModule(),
            HerdModule(),
            EmotionsModule(),
            NeedsModule(services, dataFolder, log),
            StationsModule(),
            ProductsModule(services),
            GeneticsModule(services, dataFolder, log),
        )
}

/** Rebinding and terminal cleanup must validate saved bonds even when gameplay is disabled. */
private object CompanionData : AnimalModule {
    override val id = NamespacedId.of("companion-data")

    override fun onLoad(registries: Registries) {
        registries.moduleData.register(TamingData)
        registries.moduleData.register(OwnershipData)
    }
}
