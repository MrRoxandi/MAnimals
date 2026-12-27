package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.adapter.bettermodel.BetterModelBackend
import dev.roxandi.manimals.adapter.bettermodel.onBetterModelReload
import dev.roxandi.manimals.adapter.inventory.AnimalCard
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModelStatus
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.command.MaCommands
import dev.roxandi.manimals.modules.BuiltinModules
import dev.roxandi.manimals.modules.storage.StorageModule
import org.bukkit.Server
import org.bukkit.plugin.ServicePriority
import org.bukkit.plugin.java.JavaPlugin

// Open because MockBukkit loads a generated subclass.
open class MAnimalsPlugin : JavaPlugin() {
    // Internal for the tests that drive the lifecycle.
    internal lateinit var core: MAnimalsCore
    private lateinit var external: ExternalModules

    override fun onLoad() {
        core = MAnimalsCore(this)
        external = ExternalModules(core)
        val files = core.moduleFiles
        val bridges =
            builtinModules(
                // In onLoad no plugin is enabled yet: a plugin that loads before this one is only loaded.
                hasPlugin = { server.pluginManager.getPlugin(it) != null },
                enabled = { files.enabled("bridge-$it") },
                version = pluginMeta.version,
            )
        core.loadBuiltins(
            BuiltinModules.modules(core, dataFolder.toPath(), logger::warning) +
                bridges +
                reproductionModule(this, core) +
                healthModule(this, core, files.enabled("professions")) +
                tamingModule(this, core) +
                rpModules(this, core) +
                ownershipModule(this, core, files.enabled("bridge-marriagemaster")) +
                storageModule(this, core) +
                petModule(this, core) +
                appearanceModules(core) +
                ridingModule(this, core) +
                cardModule(this, core),
        )
        MaRuntime.commands = commands(core, server)
    }

    override fun onEnable() {
        if (server.pluginManager.isPluginEnabled("BetterModel")) {
            val backend = BetterModelBackend { logger.warning(it) }
            backend.filterViewers(this) { viewer ->
                core.models === backend && core.modelReadiness().pack(viewer) == ModelStatus.READY
            }
            onBetterModelReload(this) { ready -> core.models = backend.takeIf { ready } }
        }
        val plugins = server.pluginManager.plugins
        external.collect(plugins)
        core.onEnable()
        server.pluginManager.registerEvents(external, this)
        server.servicesManager.register(MAnimals::class.java, core, this, ServicePriority.Normal)
        external.startReady()
        BuiltinModules.protectDisabled(core, this)
        core.moduleFiles.install()
        MaRuntime.enable?.invoke()
        logger.info("MAnimals ${pluginMeta.version} enabled")
    }

    override fun onDisable() {
        try {
            if (::core.isInitialized) core.onDisable()
        } finally {
            if (::external.isInitialized) external.close()
            server.servicesManager.unregisterAll(this)
        }
    }
}

internal fun commands(
    core: MAnimalsCore,
    server: Server,
): MaCommands {
    val builtin = core.storage() as? StorageModule
    if (builtin != null) core.isStoring = builtin.isStoring
    val router =
        MaCommands(core, server) { animal, player, done ->
            val storage = core.storage()
            if (storage is StorageModule && animal is Individual) {
                storage.storeAsync(animal, player, {
                    (core.animals().loaded(animal.id) as? Individual)?.copy(loadedTicks = 0)
                }) { ok -> core.scheduler.runOnEntity(player) { done(ok) } }
            } else {
                done(storage?.store(animal, player) != null)
            }
        }
    router.openCollection = { player ->
        val card = core.modules().get(NamespacedId.of("adapter/inventory")) as? AnimalCard
        card?.openCollection(player) == true
    }
    return router
}

/** The Cloud manager and the commands, filled by the bootstrap and by [MAnimalsPlugin]. */
internal object MaRuntime {
    @Volatile
    var enable: (() -> Unit)? = null

    @Volatile
    var commands: MaCommands? = null
}
