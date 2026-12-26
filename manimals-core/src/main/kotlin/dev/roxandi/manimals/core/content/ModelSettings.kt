package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.ModelStatus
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
    private val files: Map<String, MapNode>,
) {
    private class Asset(
        val id: String,
        val pos: SourcePos,
        val missing: ModelStatus,
    )

    private val names = mutableMapOf<String, Asset>()

    fun report(
        backend: ModelBackend?,
        pack: UUID?,
    ): List<String> =
        names.values.map { asset ->
            val status =
                when (val issue = backend.assetIssue(asset.id, asset.missing)) {
                    ModelStatus.BACKEND_UNAVAILABLE -> "$issue; check BetterModel and its last reload"
                    null -> pack?.let { "installed, pack $it" } ?: "PACK_UNCONFIGURED; set model_readiness.pack_id"
                    else -> "$issue; install the asset and reload BetterModel"
                }
            "model_readiness ${asset.id}: $status (${asset.pos})"
        }

    private fun record(
        model: String?,
        pos: SourcePos,
        missing: ModelStatus = ModelStatus.MISSING_MODEL,
    ) {
        if (model == null) return
        val id = modelId(model)
        val name = id?.path?.substringAfterLast('/')
        if (name.isNullOrEmpty() || name.endsWith(".bbmodel")) {
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "invalid model id: $model", pos)
        } else {
            val previous = names.putIfAbsent(name, Asset(id.value, pos, missing))
            if (previous != null && previous.id != id.value) {
                diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "duplicate model name: ${previous.id}, $id", pos)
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

    private fun MapNode.assetPositions(result: MutableMap<String, SourcePos>) {
        for ((key, entry) in entries) {
            val value = entry.value
            if (value is MapNode) value.assetPositions(result)
            if (value is ScalarNode && (key == "model" || key == "textures")) {
                result.putIfAbsent(value.value, value.pos)
            }
        }
    }

    fun validate(spec: CompiledSpecies) {
        val path = "species/${spec.id.contentId}"
        val tree = files[path]
        val pos = tree?.get("model")?.pos ?: tree?.pos ?: SourcePos("$path.yml", 1, 1)
        val positions = mutableMapOf<String, SourcePos>()
        tree?.assetPositions(positions)
        val breeds = spec.breeds.values
        val skins = spec.skins.values + spec.variants.values + breeds.flatMap { it.variants.values }
        val stages = breeds.flatMap { it.stages.values } + skins.flatMap { it.stages.values }

        fun stage(
            model: String?,
            textures: String?,
        ) {
            record(model, positions[model] ?: pos)
            record(textures, positions[textures] ?: pos, ModelStatus.MISSING_TEXTURES)
        }
        spec.stages.forEach { stage(it.model, it.textures) }
        stages.forEach { stage(it.model, it.textures) }
        skins.forEach { skin -> skin.cosmetics.values.forEach { render(it, pos) } }
    }

    fun validate(item: Cosmetic) {
        val path = "cosmetics/${item.id}"
        val pos = files[path]?.pos ?: SourcePos("$path.yml", 1, 1)
        val renders = item.species.values + item.templates.values + item.default
        renders.forEach { render(it, pos) }
        for (model in item.effects.models.values) record(model, pos)
    }
}
