package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.ModelStatus
import dev.roxandi.manimals.api.StageAppearance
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

    private fun List<MapNode>.child(key: String) = mapNotNull { it[key] as? MapNode }

    // Separate files override inline fields individually, so each asset needs its own lookup.
    private fun List<MapNode>.stage(
        model: String?,
        textures: String?,
        fallback: SourcePos,
    ) {
        record(model, firstNotNullOfOrNull { it["model"]?.pos } ?: fallback)
        record(textures, firstNotNullOfOrNull { it["textures"]?.pos } ?: fallback, ModelStatus.MISSING_TEXTURES)
    }

    fun validate(spec: CompiledSpecies) {
        val id = spec.id.contentId
        val path = "species/$id"
        val tree = files[path]
        val pos = tree?.get("model")?.pos ?: tree?.pos ?: SourcePos("$path.yml", 1, 1)

        fun List<MapNode>.looks(stages: Map<String, StageAppearance>) {
            for ((name, look) in stages) {
                val explicit = child("stages").child(name)
                val sources = if (name == "*") this + explicit else explicit
                sources.stage(look.model, look.textures, pos)
            }
        }

        fun List<MapNode>.variants(
            folder: String,
            variants: Map<String, CompiledSkin>,
        ) {
            for ((name, variant) in variants) {
                val sources = listOfNotNull(files["variants/$folder/$name"]) + child("variants").child(name)
                sources.looks(variant.stages)
            }
        }

        val species = listOfNotNull(tree)
        val stages = species.child("model").child("stages")
        spec.stages.forEach { stages.child(it.name).stage(it.model, it.textures, pos) }
        val breeds =
            spec.breeds.keys.associateWith { name ->
                listOfNotNull(files["breeds/$id/$name"]) + species.child("breeds").child(name)
            }
        spec.breeds.forEach { (name, breed) -> breeds.getValue(name).child("model").looks(breed.stages) }
        val available = species.child("skins").child("available")
        spec.skins.forEach { (name, skin) -> available.child(name).looks(skin.stages) }
        species.variants(id, spec.variants)
        spec.breeds.forEach { (name, breed) -> breeds.getValue(name).variants("$id/$name", breed.variants) }
        val skins = spec.skins.values + spec.variants.values + spec.breeds.values.flatMap { it.variants.values }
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
