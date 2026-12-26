package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.DropTable
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.YamlLoader
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

private val sections =
    buildMap {
        for (name in listOf(
            "animation",
            "behavior",
            "card",
            "emotions",
            "feeding",
            "herd",
            "needs",
            "personality",
            "pet",
            "professions",
            "scars",
            "simulation",
            "stations",
            "taming",
            "workers",
        )) {
            put(name, setOf(name))
        }
        put("genetics", setOf("traits"))
        put("ownership", setOf("limits", "owners_index", "whistle"))
        put("rp-memory", setOf("memory"))
        put("rp-interactions", setOf("rp"))
        for (name in listOf(
            "bags",
            "cosmetics",
            "drops",
            "growth",
            "health",
            "products",
            "reproduction",
            "riding",
            "rp-documents",
            "skins",
            "storage",
        )) {
            put(name, emptySet())
        }
        for (bridge in listOf(
            "craftengine",
            "customcrops",
            "marriagemaster",
            "miniplaceholders",
            "placeholderapi",
            "realisticseasons",
            "roseloot",
            "worldguard",
        )) {
            put("bridge-$bridge", emptySet())
        }
    }

internal val moduleSections = sections.values.flatten().toSet()
internal val capabilities = sections.keys.filterNot { it.startsWith("bridge-") }.toSet()

/** Startup switches and reloadable settings. Only a mechanic's own config sections can be overridden. */
public class ModuleFiles internal constructor(
    root: Path,
    private val log: (String) -> Unit,
) {
    private val directory = root.resolve("modules")
    private val legacy = root.resolve("config.yml")
    private val switches =
        read(
            legacy
                .takeIf(
                    Files::isRegularFile,
                )?.let { YamlLoader.load("config.yml", Files.readString(it)).root as? MapNode },
            mutableListOf(),
        ).first

    public fun enabled(name: String): Boolean =
        switches[name] != false &&
            when (name) {
                "reproduction" -> enabled("genetics")
                "riding" -> enabled("simulation")
                "pet" -> enabled("behavior")
                "scars" -> enabled("rp-memory")
                "bags", "workers", "professions" -> enabled("rp-memory") && enabled("rp-interactions")
                else -> true
            }

    internal fun active(spec: CompiledSpecies): CompiledSpecies =
        spec.copy(
            removedGoals = if (enabled("behavior")) spec.removedGoals else emptySet(),
            // Feeding still needs the species diet when hunger simulation is disabled.
            needs = if (enabled("needs") || enabled("feeding")) spec.needs else emptyMap(),
            genes = if (enabled("genetics")) spec.genes else emptyMap(),
            traits = if (enabled("genetics")) spec.traits else emptyMap(),
            personality = if (enabled("personality")) spec.personality else emptyMap(),
            drops = if (enabled("drops")) spec.drops else DropTable(),
            deathLoot = spec.deathLoot.takeIf { enabled("drops") },
            profile = spec.profile.takeIf { enabled("animation") },
            skins = if (enabled("skins") && enabled("cosmetics")) spec.skins else emptyMap(),
        )

    public fun install() {
        Files.createDirectories(directory)
        sections.forEach { (name, keys) ->
            val path = directory.resolve("$name.yaml")
            if (Files.notExists(path)) {
                val hint = if (keys.isEmpty()) "" else "# Optional config.yml sections: ${keys.joinToString()}\n"
                Files.writeString(path, "${hint}enabled: ${switches.getValue(name)}\n", StandardOpenOption.CREATE_NEW)
            }
        }
    }

    internal fun disabled(modules: List<AnimalModule>): Set<NamespacedId> {
        val off = mutableSetOf<NamespacedId>()
        for (module in modules) {
            val name = if (module.id.path == "adapter/inventory") "card" else module.id.path
            if (module.id == NamespacedId.of(module.id.path) && !enabled(name)) off += module.id
        }
        do {
            val size = off.size
            for (module in modules) {
                val missing = module.requires.firstOrNull { it in off } ?: continue
                if (off.add(module.id)) log("MAnimals: ${module.id} disabled because it requires $missing")
            }
        } while (size != off.size)
        return off
    }

    internal fun settings(
        defaults: MapNode?,
        diagnostics: MutableList<Diagnostic>,
        matrix: MutableList<String>? = null,
    ): MapNode? {
        val (requested, overrides) = read(defaults, diagnostics)
        matrix?.add("modules configured on: ${requested.filterValues { it }.keys.joinToString()}")
        matrix?.add("modules configured off: ${requested.filterValues { !it }.keys.joinToString()}")
        requested.forEach { (name, value) ->
            if (switches[name] != value) {
                log("MAnimals: restart to apply modules/$name.yaml enabled: $value")
                matrix?.add("modules/$name.yaml: configured=$value startup=${switches[name]}; restart to apply")
            }
        }
        return overrides.fold(defaults, ::overlay)
    }

    private fun read(
        config: MapNode?,
        diagnostics: MutableList<Diagnostic>,
    ): Pair<Map<String, Boolean>, List<MapNode>> {
        fun flag(
            section: String,
            key: String,
            default: Boolean,
        ): Boolean {
            val node = (config?.get(section) as? MapNode)?.get(key) as? ScalarNode
            return if (node?.type == ScalarType.BOOL) node.value.toBoolean() else default
        }
        val overrides = mutableListOf<MapNode>()
        val flags =
            sections.mapValues { (name, keys) ->
                val path = directory.resolve("$name.yaml")
                val fallback =
                    when {
                        name.startsWith("rp-") -> flag("rp", "enabled", false)
                        name.startsWith("bridge-") -> flag("bridges", name.removePrefix("bridge-"), true)
                        else -> true
                    }
                if (Files.notExists(path)) return@mapValues fallback
                val file = "modules/$name.yaml"
                val yaml = YamlLoader.load(file, Files.readString(path))
                diagnostics += yaml.diagnostics
                val tree = yaml.root as? MapNode
                val flag = tree?.get("enabled") as? ScalarNode
                if (tree == null || flag?.type != ScalarType.BOOL) {
                    diagnostics +=
                        Diagnostic(
                            DiagnosticCode.WRONG_VALUE,
                            "$file needs enabled: true or false",
                            SourcePos(file, 1, 1),
                        )
                    return@mapValues false
                }
                val settings = tree.copy(entries = tree.entries - "enabled")
                settings.entries.forEach { (key, entry) ->
                    if (key !in keys || entry.value !is MapNode) {
                        diagnostics +=
                            Diagnostic(DiagnosticCode.WRONG_VALUE, "invalid section '$key' in $file", entry.value.pos)
                    }
                }
                if (settings.entries.isNotEmpty()) overrides += settings
                flag.value.toBoolean()
            }
        return flags to overrides
    }
}

private fun overlay(
    base: MapNode?,
    patch: MapNode,
): MapNode {
    if (base == null) return patch
    val updates =
        patch.entries.mapValues { (key, entry) ->
            val nested = entry.value as? MapNode
            if (nested == null) entry else entry.copy(value = overlay(base[key] as? MapNode, nested))
        }
    return base.copy(entries = base.entries + updates)
}
