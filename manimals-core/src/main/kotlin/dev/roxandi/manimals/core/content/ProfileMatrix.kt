package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.behavior.CompiledBehaviors
import dev.roxandi.manimals.engine.behavior.CompiledBehavior
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode

internal fun AnimalProfile.summary(): String =
    "$id: $lifecycle damage=$damage forage=$forage lod=$lod recall=$allowRecall pauseOffline=$pauseOffline " +
        "adoption=$allowAdoption dismiss=$dismissOnDeparture maxActive=$maxActivePerOwner recovery=$recoveryTicks"

internal fun profileMatrix(
    profiles: Map<String, AnimalProfile>,
    files: Map<String, MapNode>,
    species: Map<NamespacedId, CompiledSpecies>,
    compiled: CompiledBehaviors,
): Map<String, List<String>> =
    profiles.mapValues { (id, policy) ->
        val root = files["profiles/$id"]
        buildList {
            add("profile ${policy.summary()} source=${root?.pos ?: "startup switches"}")
            if (id == "legacy") add("legacy capabilities: ${policy.capabilities.sorted().joinToString()}")
            val flags = root?.get("capabilities") as? MapNode
            flags?.entries?.forEach { (key, entry) ->
                if ((entry.value as? ScalarNode)?.value == "true" && !policy.allows(key.removePrefix("manimals:"))) {
                    add("${entry.key.pos}: $key requested but unavailable; check modules, dependencies and restart")
                }
            }
            if (policy.allows("pet")) {
                for (key in policy.species.ifEmpty { species.keys }) {
                    add(policy.handlers("$key", compiled.species[key], files["species/${key.contentId}"]))
                    compiled.stages[key]?.forEach { (stage, behavior) ->
                        add(policy.handlers("$key/$stage", behavior, files["species/${key.contentId}"]))
                    }
                }
            }
        }
    }

private fun AnimalProfile.handlers(
    species: String,
    behavior: CompiledBehavior?,
    tree: MapNode?,
): String {
    val events = behavior?.events(includeEmptyReactions = false).orEmpty().filter { it.name == "command" }
    val commands = commandNames()
    val supported = commands.filter { name -> events.any { it.args["name"] == null || it.args["name"] == name } }
    val source = tree?.get("behavior")?.pos ?: tree?.pos
    return "$species ($source): command handlers=$supported unhandled=${commands - supported.toSet()}"
}
