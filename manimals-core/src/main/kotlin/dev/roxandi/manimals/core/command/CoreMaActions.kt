package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.simulation.LodStatus
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.behavior.BehaviorGraph
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.ScalarNode
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Entity

/** [MaActions] over the running core. Every call is on the server thread; the scheduler guards the world. */
@Suppress("TooManyFunctions")
internal class CoreMaActions(
    private val core: MAnimalsCore,
) : MaActions {
    override fun reload(): LoadReport = core.reload()

    override fun validate(): LoadReport = core.validate()

    override fun revision(): Long = core.revision

    override fun species(): Collection<CompiledSpecies> = core.species().all()

    override fun speciesOf(entity: Entity): CompiledSpecies? =
        core.animals().get(entity)?.let { core.species().get(it.species) }

    override fun spawn(
        species: NamespacedId,
        breed: String?,
        genes: Map<String, Double>,
        at: Location,
    ): List<String> {
        if (!Bukkit.isPrimaryThread()) {
            core.scheduler.runAtRegion(at) { core.spawnAnimal(species, at, breed, genes) }
            return listOf("MAnimals: spawn scheduled at ${at.world?.name} ${at.x} ${at.y} ${at.z}")
        }
        val spawned = core.spawnAnimal(species, at, breed, genes)
        return listOf(
            if (spawned == null) {
                "MAnimals: cannot spawn $species; the server log says why"
            } else {
                "MAnimals: spawned ${spawned.animal.species} ${spawned.body.uniqueId} at " +
                    "${at.world?.name} ${at.x} ${at.y} ${at.z}"
            },
        )
    }

    override fun inspect(
        entity: Entity,
        source: String?,
    ): List<String> {
        val view = core.inspectView(entity) ?: return listOf("MAnimals: ${entity.uniqueId} is not an animal")
        val lines = InspectFormat.lines(view)
        return if (source == null) lines else lines + source(view.species, source)
    }

    override fun behaviorGraph(species: NamespacedId): String? =
        core.compiledBehavior(species)?.let(BehaviorGraph::mermaid)

    override fun behaviorTrace(
        entity: Entity,
        on: Boolean,
    ): Boolean {
        val brain = core.brainOf(entity) ?: return false
        brain.trace = on
        return true
    }

    override fun behaviorSet(
        entity: Entity,
        region: String,
        state: String,
    ): Boolean = core.brainOf(entity)?.goto(region, state) == true

    override fun behaviorEmit(
        entity: Entity,
        event: BehaviorEvent,
    ): Boolean {
        val brain = core.brainOf(entity) ?: return false
        brain.emit(event)
        return true
    }

    override fun timeScale(value: Double?): List<String> {
        if (value != null) core.timeScale(value)
        return listOf("MAnimals: time scale ${core.timeScale}")
    }

    override fun debugTag(entity: Entity): Boolean = core.toggleDebugTag(entity)

    override fun lod(): LodStatus = core.lodStatus()

    // The merged species tree keeps where each value came from; the layer it came through is not saved.
    @Suppress("ReturnCount")
    private fun source(
        species: NamespacedId,
        path: String,
    ): String {
        var node: RawNode =
            core.snapshot()?.files?.get("species/${species.path}")
                ?: return "MAnimals: source $path: the species file is not in the current content"
        path.split('.').forEach { part ->
            node =
                when (node) {
                    is MapNode -> node[part] ?: return "MAnimals: source $path: there is no $part"
                    is ScalarNode -> return "MAnimals: source $path: $part is inside a value"
                    else -> return "MAnimals: source $path: there is no $part"
                }
        }
        val value = if (node is ScalarNode) " = \"${node.value}\"" else ""
        return "MAnimals: source $path:$value at ${node.pos} (the layer it came from is not saved)"
    }
}
