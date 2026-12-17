package dev.roxandi.manimals.core.content

import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.YamlLoader

/**
 * `bridges.<plugin>` of `config.yml`: a bridge is on unless the key is `false`. A missing file or key keeps it on,
 * so installing the other plugin is enough for its items to work.
 */
public fun bridgeEnabled(
    config: String?,
    plugin: String,
): Boolean {
    val node = section(config, "bridges")?.get(plugin) as? ScalarNode
    return node?.type != ScalarType.BOOL || node.value.toBoolean()
}

/** RP listeners and services are registered only at startup and only on explicit opt-in. */
public fun roleplayEnabled(config: String?): Boolean {
    val node = section(config, "rp")?.get("enabled") as? ScalarNode
    return node?.type == ScalarType.BOOL && node.value.toBoolean()
}

private fun section(
    config: String?,
    name: String,
): MapNode? = (config?.let { YamlLoader.load("config.yml", it).root } as? MapNode)?.get(name) as? MapNode
