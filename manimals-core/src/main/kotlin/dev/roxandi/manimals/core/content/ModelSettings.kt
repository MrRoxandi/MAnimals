package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.core.animal.assetIssue
import dev.roxandi.manimals.core.animal.modelId
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.SourcePos
import java.util.UUID

internal fun modelPackId(
    settings: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): UUID? {
    val section = settings?.get("model_readiness") ?: return null
    val node = (section as? MapNode)?.get("pack_id")
    val text = (node as? ScalarNode)?.value
    val id = text?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    val valid = id?.takeIf { it.toString().equals(text, ignoreCase = true) }
    if (valid == null) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "model_readiness.pack_id must be a UUID", section.pos)
    }
    return valid
}

internal class ModelNames(
    private val diagnostics: MutableList<Diagnostic>,
) {
    private val names = mutableMapOf<String, String>()

    fun report(
        backend: ModelBackend?,
        pack: UUID?,
    ): List<String> =
        names.values.map { name ->
            val status =
                backend.assetIssue(name)?.name ?: pack?.let { "installed, client pack $it" } ?: "PACK_UNCONFIGURED"
            "model_readiness $name: $status"
        }

    private fun record(
        model: String?,
        pos: SourcePos,
    ) {
        if (model == null) return
        val id = modelId(model)
        val name = id?.path?.substringAfterLast('/')
        if (name.isNullOrEmpty() || name.endsWith(".bbmodel")) {
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "invalid model id: $model", pos)
        } else {
            val previous = names.putIfAbsent(name, id.value)
            if (previous != null && previous != id.value) {
                diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "duplicate model name: $previous, $id", pos)
            }
        }
    }

    private fun render(
        item: CosmeticRender?,
        pos: SourcePos,
    ) {
        when (item) {
            is CosmeticRender.Attach -> record(item.model, pos)
            is CosmeticRender.Composite -> item.pieces.forEach { render(it, pos) }
            else -> Unit
        }
    }

    fun validate(spec: CompiledSpecies) {
        val pos = SourcePos("species/${spec.id}.yml", 1, 1)
        spec.stages.forEach {
            record(it.model, pos)
            record(it.textures, pos)
        }
        val breeds = spec.breeds.values
        val skins = spec.skins.values + spec.variants.values + breeds.flatMap { it.variants.values }
        val stages = breeds.flatMap { it.stages.values } + skins.flatMap { it.stages.values }
        stages.forEach {
            record(it.model, pos)
            record(it.textures, pos)
        }
        skins.forEach { skin -> skin.cosmetics.values.forEach { render(it, pos) } }
    }

    fun validate(item: Cosmetic) {
        val pos = SourcePos("cosmetics/${item.id}.yml", 1, 1)
        val renders = item.species.values + item.templates.values + item.default
        renders.forEach { render(it, pos) }
        for (model in item.effects.models.values) record(model, pos)
    }
}
