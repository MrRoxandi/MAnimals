package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.engine.behavior.BehaviorSnapshot
import java.util.UUID

/** Everything `/ma inspect` and the debug tag show about one animal, without the world. */
internal data class InspectView(
    val id: UUID,
    val species: NamespacedId,
    val speciesName: String?,
    val breed: String?,
    val seed: Long,
    val loadedTicks: Long,
    val seenAt: Long?,
    val genes: Map<String, Gene>,
    val personality: Map<String, Double>,
    val emotions: Map<String, Double>,
    val emotionsAt: Long,
    val behavior: BehaviorSnapshot?,
    val choose: Map<String, Double>,
    val needs: Map<NamespacedId, Double> = emptyMap(),
    val weight: Double = 1.0,
    /** The life stage of the animal and the ticks it has lived in it (R-LIFE-01); null for a species without stages. */
    val stage: String? = null,
    val stageTicks: Long = 0,
    /** The traits of the animal (R-GEN-04). */
    val traits: Set<String> = emptySet(),
)

/** The text of `/ma inspect`; the order of the lines is part of the golden files. */
@Suppress("CyclomaticComplexMethod")
internal object InspectFormat {
    fun lines(view: InspectView): List<String> =
        buildList {
            add("MAnimals: animal ${view.id}")
            add("  species: ${view.species}${view.speciesName?.let { " ($it)" }.orEmpty()}")
            view.breed?.let { add("  breed: $it") }
            add("  seed: ${view.seed}")
            add(
                "  loaded: ${view.loadedTicks} ticks" +
                    (view.seenAt?.let { ", saved at $it" } ?: ", never saved"),
            )
            view.genes.forEach { (name, gene) -> add("  gene $name: ${render(gene)}") }
            view.traits.sorted().forEach { add("  trait $it") }
            view.personality.forEach { (axis, value) -> add("  personality $axis: $value") }
            if (view.emotions.isEmpty()) {
                add("  emotions: none")
            } else {
                view.emotions.forEach { (type, value) -> add("  emotion $type: $value (at ${view.emotionsAt})") }
            }
            view.needs.forEach { (need, value) -> add("  need $need: $value") }
            add("  weight: ${view.weight}")
            view.stage?.let { add("  stage: $it, ${view.stageTicks} ticks") }
            val behavior = view.behavior
            if (behavior == null) {
                add("  behavior: none")
            } else {
                add("  behavior: ${behavior.behaviorId}")
                behavior.regions.forEach { (region, chain) ->
                    add("  region $region: ${chain.lastOrNull()?.path ?: "-"}")
                }
                behavior.history.forEach { (composite, path) -> add("  history $composite: $path") }
                behavior.vars.forEach { (name, value) -> add("  var $name: ${value.value}") }
                behavior.conditions.sorted().forEach { add("  condition $it: true") }
            }
            view.choose.forEach { (path, score) -> add("  choose $path: $score") }
        }

    fun tag(view: InspectView): List<String> =
        buildList {
            add("${view.species} ${view.id}")
            view.behavior?.regions?.forEach { (region, chain) ->
                add("$region: ${chain.lastOrNull()?.path ?: "-"}")
            }
            if (view.emotions.isNotEmpty()) {
                add(view.emotions.entries.joinToString { (type, value) -> "$type ${round(value)}" })
            }
            if (view.choose.isNotEmpty()) {
                add(view.choose.entries.joinToString { (path, score) -> "$path ${round(score)}" })
            }
        }

    private fun render(gene: Gene): String =
        when (gene) {
            is Gene.Number -> gene.value.toString()
            is Gene.Alleles -> "${gene.first}/${gene.second}"
        }

    private fun round(value: Double): String = "%.2f".format(java.util.Locale.ROOT, value)
}
