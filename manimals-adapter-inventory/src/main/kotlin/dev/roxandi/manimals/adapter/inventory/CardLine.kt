package dev.roxandi.manimals.adapter.inventory

import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.JournalEntry
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.Parents
import java.util.UUID

internal data class CardLine(
    val key: String,
    val values: Map<String, String> = emptyMap(),
)

internal fun geneLines(
    genes: Map<String, Gene>,
    specs: Map<String, GeneSpec>,
    traits: Set<String>,
    exact: Boolean,
): List<CardLine> =
    buildList {
        for ((id, gene) in genes.toSortedMap()) {
            val spec = specs[id]
            val value =
                when (gene) {
                    is Gene.Number -> {
                        if (exact) gene.value.toString() else describe(gene.value, spec as? GeneSpec.Range)
                    }

                    is Gene.Alleles -> {
                        if (exact) "${gene.first} / ${gene.second}" else phenotype(gene, spec as? GeneSpec.Alleles)
                    }
                }
            val key = if (!exact && gene is Gene.Number) "gui.card.gene.$value" else "gui.card.gene.value"
            add(CardLine(key, mapOf("id" to id, "value" to value)))
        }
        traits.sorted().forEach { add(CardLine("gui.card.trait", mapOf("id" to it))) }
    }

private fun describe(
    value: Double,
    range: GeneSpec.Range?,
): String {
    if (range == null || range.max == range.min) return if (range == null) "unknown" else "typical"
    val fraction = (value - range.min) / (range.max - range.min)
    return when {
        fraction < LOWER_THIRD -> "low"
        fraction > 1 - LOWER_THIRD -> "high"
        else -> "typical"
    }
}

private fun phenotype(
    gene: Gene.Alleles,
    spec: GeneSpec.Alleles?,
): String = spec?.alleles?.firstOrNull { it == gene.first || it == gene.second } ?: "—"

internal const val GENERATIONS = 3
private const val LOWER_THIRD = 1.0 / 3

internal fun pedigreeLines(
    animal: UUID,
    ancestors: Map<UUID, Parents>,
): List<CardLine> =
    buildList {
        fun visit(
            id: UUID,
            generation: Int,
        ) {
            if (generation > GENERATIONS) return
            val parents = ancestors[id] ?: return
            for ((side, parent) in listOf("sire" to parents.sire, "dam" to parents.dam)) {
                if (parent == null) continue
                add(
                    CardLine(
                        "gui.card.pedigree.$side",
                        mapOf(
                            "generation" to generation.toString(),
                            "id" to parent.toString(),
                        ),
                    ),
                )
                visit(parent, generation + 1)
            }
        }
        visit(animal, 1)
    }

internal fun journalLines(
    entries: List<JournalEntry>,
    diagnoses: Boolean,
): List<CardLine> =
    entries.asReversed().map { entry ->
        val sensitive =
            entry.kind in setOf(JournalKind.DISEASE, JournalKind.CURE) ||
                (entry.kind == JournalKind.DEATH && entry.detail.startsWith("disease:"))
        val detail = if (diagnoses || !sensitive) entry.detail else "—"
        CardLine(
            "gui.card.journal.${entry.kind.name.lowercase()}",
            mapOf("tick" to entry.tick.toString(), "detail" to detail),
        )
    }
