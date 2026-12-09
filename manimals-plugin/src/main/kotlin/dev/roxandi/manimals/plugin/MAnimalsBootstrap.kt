package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.core.command.registerMaOnCloud
import io.papermc.paper.plugin.bootstrap.BootstrapContext
import io.papermc.paper.plugin.bootstrap.PluginBootstrap

/** Registers `/ma` on Cloud before the server starts; the core fills the handlers in [MAnimalsPlugin.onLoad]. */
public class MAnimalsBootstrap : PluginBootstrap {
    public override fun bootstrap(context: BootstrapContext) {
        MaRuntime.enable = registerMaOnCloud(context) { MaRuntime.commands }
    }
}
