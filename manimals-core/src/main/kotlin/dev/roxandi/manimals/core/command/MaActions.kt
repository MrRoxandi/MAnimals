package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.content.PackInfo
import dev.roxandi.manimals.core.simulation.LodStatus
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import org.bukkit.Location
import org.bukkit.command.CommandSender
import org.bukkit.entity.Entity

/** What the `/ma` commands do; [MaCommand] only parses and formats. */
@Suppress("TooManyFunctions")
internal interface MaActions {
    val tools: MaTools? get() = null
    val diagnostics: MaDiagnostics? get() = null

    fun reload(): LoadReport

    fun validate(): LoadReport

    fun packs(): Map<String, PackInfo> = emptyMap()

    fun togglePack(
        id: String,
        enabled: Boolean,
    ): LoadReport = error("no pack loader")

    fun tune(args: List<String>): Boolean = false

    fun revision(): Long

    fun species(): Collection<CompiledSpecies>

    /** The species of [entity], or null when it is not an animal. */
    fun speciesOf(entity: Entity): CompiledSpecies?

    /** Spawns one animal and returns the lines for [sender]. */
    fun spawn(
        species: NamespacedId,
        breed: String?,
        genes: Map<String, Double>,
        profile: String,
        at: Location,
        sender: CommandSender,
    ): List<String>

    /** All data of [entity] and, with [source], the place of a value in the species file. */
    fun inspect(
        entity: Entity,
        source: String?,
        sender: CommandSender,
    ): List<String>

    /** The Mermaid graph of the behavior of [species], or null when it has none. */
    fun behaviorGraph(species: NamespacedId): String?

    fun behaviorTrace(
        entity: Entity,
        on: Boolean,
    ): Boolean

    fun behaviorSet(
        entity: Entity,
        region: String,
        state: String,
    ): Boolean

    fun behaviorEmit(
        entity: Entity,
        event: BehaviorEvent,
    ): Boolean

    /** The current scale without [value], or the new one with it. */
    fun timeScale(
        value: Double?,
        sender: CommandSender,
    ): List<String>

    /** Turns the debug tag of [entity] on or off; true when it is on now. */
    fun debugTag(entity: Entity): Boolean

    /** How many animals run at each level of detail, and what the last server tick spent. */
    fun lod(): LodStatus
}
