package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.bridge.craftengine.CraftEngineBridge

/**
 * The modules the plugin carries. A bridge is added only when its plugin is installed and `bridges.<name>` of
 * `config.yml` is not false.
 */
internal fun builtinModules(
    hasPlugin: (String) -> Boolean,
    enabled: (String) -> Boolean,
): List<AnimalModule> =
    buildList {
        if (hasPlugin(CRAFT_ENGINE) && enabled(CRAFT_ENGINE_CONFIG)) add(CraftEngineBridge())
    }

// The name of the plugin in `paper-plugin.yml` and the key of `bridges` in `config.yml`.
private const val CRAFT_ENGINE = "CraftEngine"
private const val CRAFT_ENGINE_CONFIG = "craftengine"
