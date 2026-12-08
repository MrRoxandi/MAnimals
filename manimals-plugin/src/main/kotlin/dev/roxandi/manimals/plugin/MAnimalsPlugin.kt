package dev.roxandi.manimals.plugin

import org.bukkit.plugin.java.JavaPlugin

// Open because MockBukkit loads a generated subclass.
open class MAnimalsPlugin : JavaPlugin() {
    override fun onEnable() {
        logger.info("MAnimals ${pluginMeta.version} enabled")
    }
}
