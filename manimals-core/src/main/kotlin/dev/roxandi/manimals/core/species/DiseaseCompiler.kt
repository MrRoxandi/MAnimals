package dev.roxandi.manimals.core.species

import dev.roxandi.manimals.api.ContagionSpec
import dev.roxandi.manimals.api.CureSpec
import dev.roxandi.manimals.api.DiseaseRiskFactors
import dev.roxandi.manimals.api.DiseaseSpec
import dev.roxandi.manimals.api.DiseaseSymptoms
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode

internal fun compileDiseases(
    node: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): Map<String, DiseaseSpec> =
    node
        ?.entries
        .orEmpty()
        .mapNotNull { (id, entry) ->
            if (NamespacedId.parse("manimals:$id") == null) {
                diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "invalid disease id '$id'", entry.key.pos)
                null
            } else {
                id to DiseaseCompiler(diagnostics).read(entry.value as MapNode)
            }
        }.toMap()

private class DiseaseCompiler(
    private val diagnostics: MutableList<Diagnostic>,
) {
    private val values = ValueParser(diagnostics)

    fun read(node: MapNode): DiseaseSpec =
        DiseaseSpec(
            dailyRisk = node.chance("daily_risk", 0.0),
            risk = node.map("risk")?.let(::factors) ?: DiseaseRiskFactors(),
            contagion = node.map("contagion")?.let(::contagion),
            symptoms = node.map("symptoms")?.let(::symptoms),
            cure = node.map("cure")?.let(::cure),
            immunity = node.chance("immunity", 0.0),
            immunityPenalty = node.nonNegative("immunity_penalty", 0.0),
        )

    private fun factors(node: MapNode): DiseaseRiskFactors =
        DiseaseRiskFactors(
            crowdRadius = node.nonNegative("crowd_radius", 0.0),
            crowdLimit = node.text("crowd_limit")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            crowding = node.nonNegative("crowding", 1.0),
            dirtyAbove = node.chance("dirty_above", 1.0),
            dirt = node.nonNegative("dirt", 1.0),
            hungryBelow = node.nonNegative("hungry_below", 0.0),
            hunger = node.nonNegative("hunger", 1.0),
            seasons =
                node.map("seasons")?.entries.orEmpty().mapValues { (_, entry) ->
                    (entry.value as? ScalarNode)?.value?.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 1.0
                },
        )

    private fun contagion(node: MapNode): ContagionSpec? =
        interval(node)?.let { ContagionSpec(it, node.nonNegative("radius", 0.0), node.chance("chance", 0.0)) }

    private fun symptoms(node: MapNode): DiseaseSymptoms? =
        interval(node)?.let { DiseaseSymptoms(it, node.nonNegative("damage", 0.0)) }

    private fun cure(node: MapNode): CureSpec? =
        node.text("item")?.let(ItemRef::parse)?.let {
            CureSpec(it, node.chance("chance", 1.0), node.nonNegative("vet_mult", 1.0))
        }

    private fun interval(node: MapNode): Long? {
        val interval = node["interval"]?.let { values.duration(it)?.ticks } ?: return null
        if (interval <= 0) {
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "disease interval must be positive", node.pos)
        }
        return interval.takeIf { it > 0 }
    }

    private fun MapNode.chance(
        key: String,
        default: Double,
    ): Double = get(key)?.let(values::chance) ?: default

    private fun MapNode.nonNegative(
        key: String,
        default: Double,
    ): Double {
        val value = text(key)?.toDoubleOrNull() ?: return default
        return value.takeIf { it.isFinite() && it >= 0.0 } ?: default.also {
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "$key must be a non-negative number", pos)
        }
    }

    private fun MapNode.map(key: String): MapNode? = get(key) as? MapNode

    private fun MapNode.text(key: String): String? = (get(key) as? ScalarNode)?.value
}
