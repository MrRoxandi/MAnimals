package dev.roxandi.manimals.core.population

import dev.roxandi.manimals.api.AnimalLifecycle
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PopulationAnchor
import dev.roxandi.manimals.core.behavior.MAX_FLOCK_SIZE
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.SchemaRegistry
import org.bukkit.Material
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason

private const val MAX_ANCHORS = 64
private const val MAX_COORDINATE = 30_000_000
private const val MAX_WORLD = 4096
private const val MAX_RADIUS = 256
private const val MIN_DISTANCE = 12
private val CONVERSION = setOf(SpawnReason.NATURAL, SpawnReason.SPAWNER)
private val CONDITIONS = setOf("day", "night", "rain", "!rain")
private val NAME = Regex("[a-z0-9._/-]+")

/** One named area, with a single species and one shared set of admission limits. */
public class Habitat internal constructor(
    internal val id: String,
    internal val world: String,
    internal val profile: AnimalProfile,
    internal val species: CompiledSpecies,
    internal val breeds: Map<String, Int>,
    internal val anchors: Map<PopulationAnchor, Int>,
    internal val surfaces: Set<Material>,
    internal val conditions: Set<String>,
    internal val biomes: Set<String>,
    internal val convert: Set<SpawnReason>,
    internal val limits: Limits,
    internal val viewerRadius: Double,
)

internal data class Limits(
    val target: Int,
    val area: Int,
    val world: Int,
    val models: Int,
    val group: IntRange,
    val minimum: Int,
    val activate: Int,
    val deactivate: Int,
    val delay: Long,
)

internal fun SchemaRegistry.registerPopulations() {
    schema("populations") {
        key("profile", text(), required = true)
        key("species", text(), required = true)
        key("breeds", map(int()))
        key("convert", list(choice(*CONVERSION.map { it.name }.toTypedArray())))
        key("habitat", required = true) {
            key("world", text(), required = true)
            key("surfaces", list(text()), required = true)
            key("conditions", list(choice(*CONDITIONS.toTypedArray())))
            key("biomes", list(text()))
            val anchor =
                section {
                    for (axis in listOf("x", "y", "z")) key(axis, int(), required = true)
                    key("weight", int())
                }
            key("anchors", map(anchor), required = true)
        }
        key("population", required = true) {
            key("target-per-area", int(), required = true)
            key("max-per-area", int(), required = true)
            key("max-per-world", int(), required = true)
            key("max-models-per-world", int())
            key("group-size", numberRange(), required = true)
            key("minimum-distance", int())
            key("activation-radius", int(), required = true)
            key("deactivation-radius", int(), required = true)
            key("respawn-delay", duration(), required = true)
        }
    }
}

private fun RawNode?.text(): String = (this as? ScalarNode)?.value.orEmpty()

private fun MapNode.strings(key: String) =
    (get(key) as? ListNode)
        ?.items
        .orEmpty()
        .map { it.text() }
        .toSet()

private fun MapNode.number(
    key: String,
    default: Int = 0,
) = get(key)?.text()?.toIntOrNull() ?: default

internal class HabitatCompiler(
    private val species: Map<NamespacedId, CompiledSpecies>,
    private val profiles: Map<String, AnimalProfile>,
    private val diagnostics: MutableList<Diagnostic>,
    private val modelRadius: Double,
) {
    private val values = ValueParser(diagnostics)

    fun compile(files: Map<String, MapNode>): Map<String, Habitat> {
        val result = linkedMapOf<String, Habitat>()
        val worlds = mutableMapOf<String, Pair<Int, Int>>()
        val conversions = mutableSetOf<Triple<String, BodySpec, SpawnReason>>()
        for ((path, root) in files.filterKeys { it.startsWith("populations/") }) {
            val id = path.removePrefix("populations/")
            if (!NAME.matches(id)) error(root, "invalid population name $id")
            val area = read(id, root) ?: continue
            val caps = area.limits.world to area.limits.models
            if (worlds.getOrPut(area.world.lowercase()) { caps } != caps) {
                error(root, "inconsistent world limits for ${area.world}")
            }
            for (reason in area.convert) {
                if (!conversions.add(Triple(area.world.lowercase(), area.species.body, reason))) {
                    error(root, "ambiguous conversion for ${area.species.body} and $reason")
                }
            }
            result[id] = area
        }
        return java.util.Map.copyOf(result)
    }

    @Suppress("ReturnCount")
    private fun read(
        id: String,
        root: MapNode,
    ): Habitat? {
        val habitat = root["habitat"] as? MapNode ?: return error(root, "expected habitat")
        val world = habitat["world"].text()
        val name = root["species"].text()
        val spec =
            species[NamespacedId.parse(if (':' in name) name else "manimals:$name")]
                ?: return error(root, "unknown population species $name")
        val profile = profiles[root["profile"].text()] ?: return error(root, "unknown population profile")
        validate(profile, spec, root)
        val breeds =
            (root["breeds"] as? MapNode)?.entries.orEmpty().mapValues {
                it.value.value
                    .text()
                    .toIntOrNull()
                    ?: 0
            }
        if (breeds.any { (key, weight) -> key !in spec.breeds || weight <= 0 }) error(root, "invalid breed or weight")
        val convert = root.strings("convert").mapNotNull { name -> CONVERSION.find { it.name == name } }
        if (convert.isNotEmpty() && spec.body !is BodySpec.Vanilla) error(root, "conversion requires a native body")
        val anchors = anchors(habitat, world)
        val surfaces = surfaces(habitat)
        val limits = limits(root["population"] as? MapNode ?: return error(root, "expected population"))
        val radius = limits.activate.toDouble()
        return Habitat(
            id,
            world,
            profile,
            spec,
            breeds,
            anchors,
            surfaces,
            habitat.strings("conditions"),
            habitat.strings("biomes"),
            convert.toSet(),
            limits,
            if (spec.body is BodySpec.Carrier) minOf(radius, modelRadius) else radius,
        )
    }

    private fun validate(
        profile: AnimalProfile,
        spec: CompiledSpecies,
        root: MapNode,
    ) {
        val incompatible = profile.species.isNotEmpty() && spec.id !in profile.species
        if (profile.lifecycle != AnimalLifecycle.EPHEMERAL || incompatible ||
            profile.capabilities.any { it !in setOf("behavior", "animation", "simulation", "herd", "personality") }
        ) {
            error(root, "population requires an ephemeral profile without persistent modules")
        }
    }

    private fun anchors(
        habitat: MapNode,
        world: String,
    ): Map<PopulationAnchor, Int> {
        val result = linkedMapOf<PopulationAnchor, Int>()
        (habitat["anchors"] as? MapNode)?.entries?.forEach { (name, entry) ->
            val node = entry.value as? MapNode ?: return@forEach
            val weight = node.number("weight", 1)
            val coords = listOf("x", "y", "z").map { node.number(it, Int.MAX_VALUE) }
            if (weight <= 0 || coords.any { it !in -MAX_COORDINATE..MAX_COORDINATE } || !NAME.matches(name)) {
                error(node, "invalid anchor coordinates, name or weight")
            }
            result[PopulationAnchor(world, name, coords[0], coords[1], coords[2])] = weight
        }
        if (world.isBlank() ||
            result.size !in 1..MAX_ANCHORS
        ) {
            error(habitat, "expected world and 1..$MAX_ANCHORS anchors")
        }
        return result
    }

    private fun surfaces(habitat: MapNode): Set<Material> {
        val surfaces = habitat.strings("surfaces")
        val blocks = surfaces.mapNotNull { Material.matchMaterial(it) }.toSet()
        val unsafe = blocks.any { !it.isSolid || !it.isOccluding || it == Material.MAGMA_BLOCK }
        if (blocks.isEmpty() || blocks.size != surfaces.size || unsafe) {
            error(habitat, "surfaces must be safe solid full blocks")
        }
        val conditions = habitat.strings("conditions")
        if (habitat.strings("biomes").any { NamespacedId.parse(it) == null }) {
            error(habitat, "expected qualified biome names")
        }
        if (conditions.containsAll(setOf("day", "night")) || conditions.containsAll(setOf("rain", "!rain"))) {
            error(habitat, "conflicting habitat conditions")
        }
        return blocks
    }

    private fun limits(node: MapNode): Limits {
        val range = node["group-size"]?.let(values::numberRange)
        val group = (range?.from?.toInt() ?: 0)..(range?.to?.toInt() ?: 0)
        val world = node.number("max-per-world")
        val limits =
            Limits(
                node.number("target-per-area"),
                node.number("max-per-area"),
                world,
                node.number("max-models-per-world", world),
                group,
                node.number("minimum-distance", MIN_DISTANCE),
                node.number("activation-radius"),
                node.number("deactivation-radius"),
                node["respawn-delay"]?.let(values::duration)?.ticks ?: 0,
            )
        val integral = range?.from == group.first.toDouble() && range.to == group.last.toDouble()
        limits.validate(node, integral)
        return limits
    }

    private fun Limits.validate(
        node: MapNode,
        integral: Boolean,
    ) {
        val worldValid = world <= MAX_WORLD && models in 0..world
        if (target !in 1..area || area > world || !worldValid) {
            error(node, "expected 1 <= target <= area <= world <= $MAX_WORLD and models within world")
        }
        val radii = minimum in 1 until activate && activate < deactivate && deactivate <= MAX_RADIUS
        if (!radii || delay <= 0) {
            error(node, "expected positive delay and minimum < activation < deactivation <= $MAX_RADIUS")
        }
        if (!integral || group.first !in 1..group.last || group.last > minOf(area, MAX_FLOCK_SIZE)) {
            error(node, "invalid integral group-size")
        }
    }

    private fun error(
        node: RawNode,
        message: String,
    ): Nothing? {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos)
        return null
    }
}
