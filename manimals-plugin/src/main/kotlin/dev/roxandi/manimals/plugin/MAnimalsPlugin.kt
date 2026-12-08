package dev.roxandi.manimals.plugin

import org.bukkit.plugin.java.JavaPlugin

class MAnimalsPlugin : JavaPlugin() {
    override fun onEnable() {
        logger.info("MAnimals ${pluginMeta.version} enabled")
    }
}
