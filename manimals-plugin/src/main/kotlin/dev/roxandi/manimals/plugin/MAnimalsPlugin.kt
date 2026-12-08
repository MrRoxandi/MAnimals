package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.command.MaCommand
import org.bukkit.plugin.java.JavaPlugin

// Open because MockBukkit loads a generated subclass.
open class MAnimalsPlugin : JavaPlugin() {
    // Internal for the tests that drive the lifecycle.
    internal lateinit var core: MAnimalsCore

    override fun onLoad() {
        core = MAnimalsCore(this)
        core.onLoad(emptyList())
    }

    override fun onEnable() {
        core.onEnable()
        getCommand("ma")?.let { command ->
            val ma = MaCommand(core::reload, core::validate) { core.revision }
            command.setExecutor(ma)
            command.tabCompleter = ma
        }
        logger.info("MAnimals ${pluginMeta.version} enabled")
    }

    override fun onDisable() {
        core.onDisable()
    }
}
