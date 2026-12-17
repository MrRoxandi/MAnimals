package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.adapter.bettermodel.BetterModelBackend
import dev.roxandi.manimals.adapter.bettermodel.onBetterModelReload
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.command.MaCommands
import dev.roxandi.manimals.core.content.bridgeEnabled
import dev.roxandi.manimals.core.content.roleplayEnabled
import dev.roxandi.manimals.modules.BuiltinModules
import org.bukkit.plugin.java.JavaPlugin

// Open because MockBukkit loads a generated subclass.
open class MAnimalsPlugin : JavaPlugin() {
    // Internal for the tests that drive the lifecycle.
    internal lateinit var core: MAnimalsCore

    override fun onLoad() {
        core = MAnimalsCore(this)
        val config = dataFolder.resolve("config.yml").takeIf { it.isFile }?.readText()
        val roleplay = roleplayEnabled(config)
        val bridges =
            builtinModules(
                // In onLoad no plugin is enabled yet: a plugin that loads before this one is only loaded.
                hasPlugin = { server.pluginManager.getPlugin(it) != null },
                enabled = { bridgeEnabled(config, it) },
                version = pluginMeta.version,
            )
        core.onLoad(
            BuiltinModules.modules(core, dataFolder.toPath(), logger::warning) +
                bridges +
                reproductionModule(this, core) +
                healthModule(this, core, roleplay) +
                tamingModule(this, core) +
                rpModules(this, core, roleplay) +
                ownershipModule(this, core, bridgeEnabled(config, "marriagemaster")) +
                storageModule(this, core) +
                petModule(this, core) +
                appearanceModules(core) +
                ridingModule(this, core) +
                cardModule(this, core),
        )
        MaRuntime.commands = MaCommands(core, server)
    }

    override fun onEnable() {
        // A server cannot enable the plugin without BetterModel; only the tests run without it.
        if (server.pluginManager.isPluginEnabled("BetterModel")) {
            val backend = BetterModelBackend { logger.warning(it) }
            // BetterModel reads its models after every plugin is enabled; until then nothing is missing.
            onBetterModelReload(this) {
                core.models = backend
                core.redraw()
            }
        }
        core.onEnable()
        MaRuntime.enable?.invoke()
        logger.info("MAnimals ${pluginMeta.version} enabled")
    }

    override fun onDisable() {
        core.onDisable()
    }
}

/** The Cloud manager and the commands, filled by the bootstrap and by [MAnimalsPlugin]. */
internal object MaRuntime {
    @Volatile
    var enable: (() -> Unit)? = null

    @Volatile
    var commands: MaCommands? = null
}
