package dev.roxandi.manimals.core.species

import dev.roxandi.manimals.api.IncubationSpec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.ReproductionSpec
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode

internal fun hybridSpecs(
    node: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): Map<NamespacedId, NamespacedId> =
    node
        ?.entries
        .orEmpty()
        .mapNotNull { (key, entry) ->
            val mate = speciesId(key)
            val child = (entry.value as? ScalarNode)?.value?.let(::speciesId)
            if (mate != null && child != null) {
                mate to child
            } else {
                diagnostics +=
                    Diagnostic(
                        DiagnosticCode.WRONG_VALUE,
                        "hybrid must map a species id to a species id",
                        entry.key.pos,
                    )
                null
            }
        }.toMap()

private fun speciesId(value: String): NamespacedId? =
    NamespacedId.parse(if (':' in value) value else "${NamespacedId.DEFAULT_NAMESPACE}:$value")

internal fun reproductionSpec(
    tree: MapNode,
    diagnostics: MutableList<Diagnostic>,
): ReproductionSpec? = (tree["reproduction"] as? MapNode)?.let { ReproductionCompiler(it, diagnostics).compile() }

private class ReproductionCompiler(
    private val source: MapNode,
    private val diagnostics: MutableList<Diagnostic>,
) {
    private val values = ValueParser(diagnostics)

    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    fun compile(): ReproductionSpec? {
        val eggs = source.value("type") == "eggs"
        val incubation = if (eggs) incubation() ?: return null else null
        val gestation = source["gestation"]
        val length = duration((gestation as? MapNode)?.get("duration") ?: gestation)
        if (!eggs && (length == null || length == 0L)) return missing("live reproduction requires a positive gestation")
        val cooldown = source["cooldown"]
        val female = if (cooldown is MapNode) duration(cooldown["female"]) else duration(cooldown)
        val male = if (cooldown is MapNode) duration(cooldown["male"]) else female
        return ReproductionSpec(
            minHunger = source.number("min_hunger", 0.0, MAX_SATISFACTION) ?: 0.0,
            gestation = length ?: 0,
            hungerMultiplier = (gestation as? MapNode)?.number("hunger_mult", 1.0, Double.MAX_VALUE) ?: 1.0,
            femaleCooldown = female ?: 0,
            maleCooldown = male ?: 0,
            seasons = source.list("seasons").toSet(),
            incubation = incubation,
            pairingItem = source.value("pairing_item")?.let(ItemRef::parse),
            castrationItem = source.value("castration_item")?.let(ItemRef::parse),
            pairingRadius = source.number("pairing_radius", 0.0, Double.MAX_VALUE) ?: 0.0,
            inbreedingPenalty = source.number("inbreeding_penalty", 0.0, Double.MAX_VALUE) ?: 0.0,
        )
    }

    @Suppress("ReturnCount")
    private fun incubation(): IncubationSpec? {
        val incubation = source["incubation"] as? MapNode ?: return missing("egg reproduction requires incubation")
        val duration = duration(incubation["duration"]) ?: incubation.value("days")?.toIntOrNull()?.times(GAME_DAY)
        if (duration == null || duration <= 0) return missing("incubation requires a positive duration or days")
        val imprint = source["imprinting"] as? MapNode
        return IncubationSpec(
            duration = duration,
            coldLimit = duration(incubation["cold_limit"])?.coerceAtLeast(1L) ?: Long.MAX_VALUE,
            needsWarmth = incubation.value("needs_warmth") == "true",
            warmth = incubation.list("warmth").mapNotNull(ItemRef::parse).toSet(),
            egg = incubation.value("egg")?.let(ItemRef::parse) ?: ItemRef("minecraft", "egg"),
            clutch = source.value("clutch")?.toIntOrNull()?.takeIf { it > 0 } ?: 1,
            imprintRadius = imprint?.number("radius", 0.0, Double.MAX_VALUE) ?: 0.0,
            imprintTrust = imprint?.number("trust", 0.0, MAX_SATISFACTION) ?: DEFAULT_IMPRINT_TRUST,
        )
    }

    private fun duration(node: RawNode?): Long? =
        if ((node as? ScalarNode)?.value == "0") 0 else node?.let { values.duration(it)?.ticks }

    private fun MapNode.value(key: String): String? = (get(key) as? ScalarNode)?.value

    private fun MapNode.list(key: String): List<String> =
        (get(key) as? ListNode)?.items.orEmpty().mapNotNull {
            (it as? ScalarNode)?.value
        }

    private fun MapNode.number(
        key: String,
        min: Double,
        max: Double,
    ): Double? {
        val text = value(key) ?: return null
        return text.toDoubleOrNull()?.takeIf { it in min..max } ?: missing("$key must be between $min and $max")
    }

    private fun missing(message: String): Nothing? {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, source.pos)
        return null
    }
}

private const val GAME_DAY = 24_000L
private const val MAX_SATISFACTION = 100.0
private const val DEFAULT_IMPRINT_TRUST = 80.0
