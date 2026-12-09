package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.ScalarType
import dev.roxandi.manimals.engine.config.YamlLoader

/**
 * `bridges.<plugin>` of `config.yml`: a bridge is on unless the key is `false`. A missing file or key keeps it on,
 * so installing the other plugin is enough for its items to work.
 */
public fun bridgeEnabled(
    config: String?,
    plugin: String,
): Boolean {
    val node = (bridgeConfig(config)?.get(plugin)) as? ScalarNode
    return node?.type != ScalarType.BOOL || node.value.toBoolean()
}

private fun bridgeConfig(config: String?): MapNode? =
    (config?.let { YamlLoader.load("config.yml", it).root } as? MapNode)?.get("bridges") as? MapNode
