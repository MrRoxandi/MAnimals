package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.AnimalLifecycle
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.DamagePolicy
import dev.roxandi.manimals.api.ForagePolicy
import dev.roxandi.manimals.api.LodPolicy
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PetCommands
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.ListNode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.ScalarType
import dev.roxandi.manimals.engine.config.closest
import dev.roxandi.quill.core.SchemaRegistry

private val ROOT = setOf("id", "lifecycle", "capabilities", "policies", "species")
internal val PROFILE_COMMANDS = PetCommands.ALL.toSet() + setOf("pet", "play")
private val POLICIES =
    setOf(
        "damage",
        "forage",
        "lod",
        "offline-simulation",
        "summon",
        "whistle-trust",
        "command-trust",
        "start-trust",
        "max-active-per-owner",
        "departure",
        "recovery-ticks",
        "adoption",
    )
private val ID = Regex("([a-z0-9_.-]+:)?[a-z0-9_./-]+")
private const val MAX_TRUST = 100.0
internal val persistentCapabilities = setOf("taming", "ownership", "storage", "bags", "reproduction", "cosmetics")

internal fun NamespacedId.key() = value.removePrefix("manimals:")

internal fun AnimalProfile.commandNames(): List<String> =
    PROFILE_COMMANDS.filter { it in PetCommands.ALL || it in commandTrust }

private inline fun <reified T : Enum<T>> choices() =
    enumValues<T>().associateBy { it.name.lowercase().replace('_', '-') }

internal fun SchemaRegistry.registerAnimalProfiles() {
    schema("profiles") {
        key("id", text())
        key("species", list(text()))
        key("lifecycle", choice(*choices<AnimalLifecycle>().keys.toTypedArray()))
        key("capabilities", map(bool()), required = true)
        key("policies") {
            key("damage", choice(*choices<DamagePolicy>().keys.toTypedArray()))
            key("forage", choice(*choices<ForagePolicy>().keys.toTypedArray()))
            key("lod", choice(*choices<LodPolicy>().keys.toTypedArray()))
            key("offline-simulation", choice("simulate", "paused"))
            key("summon", choice("disabled", "same-world-safe"))
            key("whistle-trust", decimal())
            key("command-trust") { PROFILE_COMMANDS.forEach { key(it, decimal()) } }
            key("start-trust", decimal())
            key("max-active-per-owner", int())
            key("departure", choice("stay", "dismiss"))
            key("recovery-ticks", int())
            key("adoption", choice("deny", "allow"))
        }
    }
}

@Suppress("TooManyFunctions")
internal class ProfileCompiler(
    switches: ModuleFiles?,
    implementations: Modules?,
    private val diagnostics: MutableList<Diagnostic>,
) {
    private val modules = implementations?.all().orEmpty()
    private val registered = modules.map { it.id.key() }.toSet()
    private val known = capabilities + registered

    // Legacy core data (including rolled genes) exists even without a module consuming it.
    private val available = known.filterTo(mutableSetOf()) { switches?.enabled(it) != false }
    private val provided =
        if (implementations == null) {
            known
        } else {
            registered +
                setOf(
                    "behavior",
                    "animation",
                    "simulation",
                    "feeding",
                    "growth",
                    "drops",
                    "scars",
                    "bags",
                    "workers",
                    "professions",
                ) +
                listOfNotNull("card".takeIf { "adapter/inventory" in registered })
        }
    private val dependencies =
        buildMap {
            put("ownership", setOf("taming"))
            put("pet", setOf("ownership", "behavior"))
            put("products", setOf("needs"))
            put("storage", setOf("ownership"))
            put("skins", setOf("cosmetics"))
            put("reproduction", setOf("genetics"))
            put("riding", setOf("simulation", "ownership", "cosmetics"))
            put("scars", setOf("rp-memory"))
            put("rp-interactions", setOf("rp-memory"))
            put("bags", setOf("rp-interactions"))
            put("workers", setOf("rp-interactions"))
            put("professions", setOf("rp-interactions"))
            modules.forEach { module ->
                val name = module.id.key()
                put(name, get(name).orEmpty() + module.requires.map { it.key() })
            }
        }
    private val legacy = effective(available)
    private val enabled =
        effective(
            provided.intersect(available).filterNotTo(mutableSetOf()) {
                it == "taming" && ("ownership" !in provided || "ownership" !in available)
            },
        )

    fun matrix(details: List<String>): List<String> =
        if (modules.isEmpty() && details.isEmpty()) {
            details
        } else {
            details + "active capabilities: ${enabled.sorted().joinToString()}"
        }

    private fun effective(candidates: Set<String>) =
        candidates.toMutableSet().apply {
            while (removeIf { !containsAll(dependencies[it].orEmpty()) }) {
                // A disabled dependency also removes its transitive dependents.
            }
        }

    fun compile(
        files: Map<String, MapNode>,
        species: Map<NamespacedId, CompiledSpecies>,
    ): Map<String, AnimalProfile> {
        if (registered.isNotEmpty()) warnUnknownModules(files)
        val result = mutableMapOf("legacy" to AnimalProfile("legacy", legacy, allowRecall = "ownership" in legacy))
        files.filterKeys { it.startsWith("profiles/") }.forEach { (path, root) ->
            val id = path.removePrefix("profiles/")
            if (!ID.matches(id) || id == "legacy" || root["id"]?.let { text(it) != id.substringAfter(':') } == true) {
                error(root, "profile id must match its file; legacy is reserved")
            } else {
                result[id] = compile(id, root, species)
            }
        }
        return java.util.Map.copyOf(result)
    }

    private fun warnUnknownModules(files: Map<String, MapNode>) {
        files.filterKeys { it.startsWith("species/") }.values.forEach { root ->
            (root["modules"] as? ListNode)?.items.orEmpty().forEach { node ->
                val name = text(node)?.removePrefix("manimals:")
                if (name != null && name !in known) {
                    diagnostics +=
                        Diagnostic(
                            DiagnosticCode.UNUSED_PARAM,
                            "unknown species module $name; modules is metadata",
                            node.pos,
                        )
                }
            }
        }
    }

    private fun compile(
        id: String,
        root: MapNode,
        species: Map<NamespacedId, CompiledSpecies>,
    ): AnimalProfile {
        checkKeys(root, ROOT)
        val requested = requested(root)
        val lifecycle = choice(root["lifecycle"], AnimalLifecycle.PERSISTENT)
        val policy = section(root, "policies")
        val commands = policy?.let { section(it, "command-trust") }
        checkKeys(policy, POLICIES)
        checkKeys(commands, PROFILE_COMMANDS)
        val recall = option(policy?.get("summon"), "disabled", "same-world-safe")
        validate(root, requested, lifecycle, policy, recall)
        val base =
            AnimalProfile(
                id,
                requested.intersect(enabled),
                lifecycle,
                damage = choice(policy?.get("damage"), DamagePolicy.NORMAL),
                forage = choice(policy?.get("forage"), ForagePolicy.VISUAL_FORAGE),
                lod = choice(policy?.get("lod"), LodPolicy.DISTANCE),
                pauseOffline = option(policy?.get("offline-simulation"), "simulate", "paused"),
                allowRecall = recall && "ownership" in enabled,
                whistleTrust = policy?.get("whistle-trust")?.let(::trust),
                commandTrust = commands?.entries.orEmpty().mapValues { trust(it.value.value) },
                startTrust = policy?.get("start-trust")?.let(::trust),
                maxActivePerOwner = policy?.get("max-active-per-owner")?.let(::limit),
                species = root["species"]?.let { references(it, species) }.orEmpty(),
            )
        val dismiss = option(policy?.get("departure"), "stay", "dismiss")
        val recovery = policy?.get("recovery-ticks")?.let(::limit)
        val companion = "pet" in requested && base.maxActivePerOwner != null
        if ((dismiss || recovery != null) && !companion) {
            error(root, "departure and recovery require pet and max-active-per-owner")
        }
        return AnimalProfile(base, dismiss, recovery, option(policy?.get("adoption"), "deny", "allow"))
    }

    private fun validate(
        root: MapNode,
        requested: Set<String>,
        lifecycle: AnimalLifecycle,
        policy: MapNode?,
        recall: Boolean,
    ) {
        if (lifecycle == AnimalLifecycle.EPHEMERAL && requested.any { it in persistentCapabilities }) {
            error(root, "ephemeral animals cannot carry persistent ownership, cargo or offspring")
        }
        val ownerPolicy = recall || policy?.get("max-active-per-owner") != null || policy?.get("whistle-trust") != null
        if (ownerPolicy && "ownership" !in requested) error(root, "owner limits and recall require ownership")
        if ("taming" in requested && "ownership" !in requested) error(root, "taming requires ownership")
        if (policy?.get("command-trust") != null && "pet" !in requested) error(policy, "command-trust requires pet")
        if (policy?.get("start-trust") != null && "taming" !in requested) error(policy, "start-trust requires taming")
    }

    private fun limit(node: RawNode): Int? {
        val count = text(node)?.toIntOrNull()?.takeIf { it > 0 }
        if (count == null) error(node, "expected a positive owner limit")
        return count
    }

    private fun references(
        node: RawNode,
        species: Map<NamespacedId, CompiledSpecies>,
    ): Set<NamespacedId> {
        val ids = (node as? ListNode)?.items.orEmpty()
        if (ids.isEmpty()) error(node, "species must be a non-empty list")
        return ids
            .mapNotNull { item ->
                val name = text(item).orEmpty()
                val id = NamespacedId.parse(if (':' in name) name else "manimals:$name")
                if (id !in species) error(item, "unknown species $name")
                id
            }.toSet()
    }

    private fun requested(root: MapNode): Set<String> {
        val flags = section(root, "capabilities")
        if (flags == null) error(root, "a profile needs capabilities")
        val requested = mutableSetOf<String>()
        val seen = mutableSetOf<String>()
        flags?.entries?.forEach { (name, entry) ->
            val key = name.removePrefix("manimals:")
            val node = entry.value
            when {
                key !in known || !seen.add(key) -> {
                    val suggestion = closest(key, known - key)?.let { "; did you mean $it?" }.orEmpty()
                    error(entry.key, "unknown or repeated capability $name$suggestion")
                }

                node !is ScalarNode || node.type != ScalarType.BOOL -> {
                    error(node, "expected true or false for $name")
                }

                node.value.toBoolean() -> {
                    requested += key
                }
            }
        }
        requested.forEach { key ->
            val missing = dependencies[key].orEmpty() - requested
            if (missing.isNotEmpty()) {
                val at = flags?.get(key) ?: flags?.get("manimals:$key") ?: root
                error(at, "$key requires ${missing.joinToString()}")
            }
        }
        return requested
    }

    private fun checkKeys(
        root: MapNode?,
        allowed: Collection<String>,
    ) {
        root?.entries?.forEach { (key, entry) ->
            if (key !in allowed) error(entry.value, "unknown profile key $key")
        }
    }

    private fun section(
        root: MapNode,
        key: String,
    ): MapNode? {
        val node = root[key] ?: return null
        if (node !is MapNode) error(node, "$key must be a mapping")
        return node as? MapNode
    }

    private fun text(node: RawNode): String? = (node as? ScalarNode)?.value

    private fun trust(node: RawNode): Double {
        val value = text(node)?.toDoubleOrNull()?.takeIf { it in 0.0..MAX_TRUST }
        if (value == null) error(node, "trust must be in 0..100")
        return value ?: 0.0
    }

    private fun option(
        node: RawNode?,
        off: String,
        on: String,
    ): Boolean {
        if (node == null) return false
        if (text(node) !in listOf(off, on)) error(node, "expected $off or $on")
        return text(node) == on
    }

    private inline fun <reified T : Enum<T>> choice(
        node: RawNode?,
        default: T,
    ): T {
        if (node == null) return default
        val options = choices<T>()
        val result = options[text(node)]
        if (result == null) error(node, "expected one of ${options.keys.joinToString()}")
        return result ?: default
    }

    private fun error(
        node: RawNode,
        message: String,
    ) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos)
    }
}
