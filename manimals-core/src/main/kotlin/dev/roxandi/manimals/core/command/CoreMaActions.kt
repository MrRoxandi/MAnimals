package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.content.contentId
import dev.roxandi.manimals.core.i18n.Localization
import dev.roxandi.manimals.core.scheduler.regionized
import dev.roxandi.manimals.core.simulation.LodStatus
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.behavior.BehaviorGraph
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.command.CommandSender
import org.bukkit.entity.Entity

/** [MaActions] over the running core. Every call is on the server thread; the scheduler guards the world. */
@Suppress("TooManyFunctions")
internal class CoreMaActions(
    private val core: MAnimalsCore,
    private val lang: () -> Localization = { core.localization },
) : MaActions {
    override val tools = MaTools(core)
    override val diagnostics = MaDiagnostics(core)

    override fun reload(): LoadReport = core.reload()

    override fun packs() = core.packs()

    override fun togglePack(
        id: String,
        enabled: Boolean,
    ): LoadReport = core.togglePack(id, enabled)

    override fun validate(): LoadReport = core.validate()

    override fun tune(args: List<String>): Boolean = core.tune(args)

    override fun revision(): Long = core.revision

    override fun species(): Collection<CompiledSpecies> = core.species().all()

    override fun speciesOf(entity: Entity): CompiledSpecies? =
        core.animals().get(entity)?.let { core.species().get(it.species) }

    override fun spawn(
        species: NamespacedId,
        breed: String?,
        genes: Map<String, Double>,
        profile: String,
        at: Location,
        sender: CommandSender,
    ): List<String> {
        if (profile !in core.snapshot()?.profiles.orEmpty()) {
            return listOf(line("command.spawn.profile", sender))
        }
        val message =
            if (regionized || !Bukkit.isPrimaryThread()) {
                core.scheduler.runAtRegion(at) { core.spawnAnimal(species, at, breed, genes, profile) }
                line("command.spawn.scheduled", sender, "where" to where(at))
            } else {
                val spawned = core.spawnAnimal(species, at, breed, genes, profile)
                if (spawned == null) {
                    line("command.spawn.cannot", sender, "species" to species.toString())
                } else {
                    line(
                        "command.spawn.done",
                        sender,
                        "species" to spawned.animal.species.toString(),
                        "id" to spawned.body.uniqueId.toString(),
                        "where" to where(at),
                    )
                }
            }
        return listOf(message)
    }

    override fun inspect(
        entity: Entity,
        source: String?,
        sender: CommandSender,
    ): List<String> {
        val view =
            core.inspectView(entity)
                ?: return listOf(line("command.inspect.notAnimal", sender, "id" to entity.uniqueId.toString()))
        val lines = InspectFormat.lines(view)
        return if (source == null) lines else lines + source(view.species, source, sender)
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

    override fun timeScale(
        value: Double?,
        sender: CommandSender,
    ): List<String> {
        if (value != null) core.timeScale(value)
        return listOf(line("command.time.scale", sender, "scale" to core.timeScale.toString()))
    }

    override fun debugTag(entity: Entity): Boolean = core.toggleDebugTag(entity)

    override fun lod(): LodStatus = core.lodStatus()

    private fun where(at: Location): String = "${at.world?.name} ${at.x} ${at.y} ${at.z}"

    private fun line(
        key: String,
        sender: CommandSender,
        vararg values: Pair<String, String>,
    ): String = lang().line(key, sender, values.toMap())

    // The merged species tree keeps where each value came from; the layer it came through is not saved.
    @Suppress("ReturnCount")
    private fun source(
        species: NamespacedId,
        path: String,
        sender: CommandSender,
    ): String {
        var node: RawNode =
            core.snapshot()?.files?.get("species/${species.contentId}")
                ?: return line("command.inspect.source.missing", sender, "path" to path)
        path.split('.').forEach { part ->
            node =
                when (node) {
                    is MapNode -> {
                        node[part] ?: return line(
                            "command.inspect.source.noPart",
                            sender,
                            "path" to path,
                            "part" to part,
                        )
                    }

                    is ScalarNode -> {
                        return line(
                            "command.inspect.source.inside",
                            sender,
                            "path" to path,
                            "part" to part,
                        )
                    }

                    else -> {
                        return line("command.inspect.source.noPart", sender, "path" to path, "part" to part)
                    }
                }
        }
        val value = if (node is ScalarNode) " = \"${node.value}\"" else ""
        return line(
            "command.inspect.source.value",
            sender,
            "path" to path,
            "value" to value,
            "pos" to node.pos.toString(),
        )
    }
}
