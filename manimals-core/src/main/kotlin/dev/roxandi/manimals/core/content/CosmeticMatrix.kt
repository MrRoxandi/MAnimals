package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.Vec3
import dev.roxandi.manimals.core.animal.look
import dev.roxandi.manimals.core.animal.modelId
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.life.StageAge
import dev.roxandi.manimals.engine.model.BoneTagParser
import dev.roxandi.manimals.engine.model.missingTags
import dev.roxandi.quill.core.SourcePos

internal fun cosmeticMatrix(
    species: Collection<CompiledSpecies>,
    catalog: Collection<Cosmetic>,
    backend: ModelBackend?,
    diagnostics: MutableList<Diagnostic>,
): List<String> {
    val names = mutableMapOf<String, String>()
    val cache = mutableMapOf<String, Set<String>>()

    fun bones(model: String): Set<String> =
        cache.getOrPut(model) {
            val pos = SourcePos(model, 1, 1)
            val name = model.substringAfter(':').substringAfterLast('/')
            val previous = names.put(name, model)
            if (previous != null) {
                diagnostics += Diagnostic(DiagnosticCode.MISSING_BONE, "duplicate model name: $previous, $model", pos)
            }
            val id = modelId(model)
            val found = id?.let { backend?.listBones(it) }.orEmpty()
            BoneTagParser.parseAll(found.toList()).problems.forEach {
                diagnostics += Diagnostic(DiagnosticCode.INVALID_BONE, it, pos)
            }
            found
        }
    return species.flatMap { spec ->
        val stages = spec.stages.mapNotNull { it.model }.associateWith(::bones)
        if (backend != null) validateSkins(spec, ::bones, diagnostics)
        catalog.map { item ->
            val render = item.forSpecies(spec)
            val slot = spec.cosmeticSlots[item.slot]
            val result =
                when {
                    render == null || slot == null -> {
                        "-"
                    }

                    backend == null || stages.isEmpty() -> {
                        "?"
                    }

                    else -> {
                        val missing =
                            spec.stages
                                .filter { item.requiresStage == null || item.requiresStage == it.name }
                                .filter { !render.matches(stages[it.model].orEmpty(), slot.bones) }
                        if (missing.isNotEmpty()) {
                            val namesOfStages = missing.map { it.name }
                            val detail = "${spec.id}: ${item.id} missing bones in $namesOfStages"
                            diagnostics +=
                                Diagnostic(
                                    DiagnosticCode.MISSING_BONE,
                                    detail,
                                    SourcePos("cosmetics/${item.id}.yml", 1, 1),
                                )
                        }
                        if (missing.isEmpty()) "+" else "!"
                    }
                }
            "${spec.id} × ${item.id}: $result"
        }
    }
}

private fun CompiledSpecies.baseModels(
    skin: CompiledSkin,
    stage: String,
): Set<String> {
    val age = StageAge(stage)
    return (breeds.values + null)
        .filter { skin.allows(it?.id) }
        .flatMapTo(mutableSetOf()) { breed ->
            val choices = variants.keys + breed?.variants.orEmpty().keys + null
            choices.mapNotNull { look(breed, age, 1.0, variant = it).model }
        }
}

private fun validateSkins(
    spec: CompiledSpecies,
    bones: (String) -> Set<String>,
    diagnostics: MutableList<Diagnostic>,
) {
    for (skin in spec.skins.values) {
        val common = skin.stages["*"]
        for (stage in spec.stages.map { it.name }) {
            val model = skin.stages[stage]?.model ?: common?.model
            val textures = skin.stages[stage]?.textures ?: common?.textures
            val missing = model?.let { missingTags(spec.baseModels(skin, stage).flatMap(bones), bones(it)) }.orEmpty()
            val noTextures = textures?.let { bones(it).isEmpty() } == true
            if (missing.isNotEmpty() || noTextures) {
                val issue = if (noTextures) "missing textures $textures" else "missing bones $missing"
                diagnostics +=
                    Diagnostic(
                        DiagnosticCode.SKIN_BONES,
                        "${spec.id}: ${skin.id} ($stage) $issue",
                        SourcePos("species/${spec.id.path}.yml", 1, 1),
                    )
            }
        }
    }
}

private fun Cosmetic.forSpecies(spec: CompiledSpecies): CosmeticRender? {
    if (spec.id.path in species) return species[spec.id.path]
    val key = spec.templates.firstOrNull { it in templates }
    return if (key == null) default else templates[key]
}

private fun CosmeticRender.matches(
    bones: Set<String>,
    slots: List<String>,
): Boolean =
    when (this) {
        is CosmeticRender.Part -> {
            bones.any { it.substringBefore('@') == "part#${part.substringBefore('@')}" }
        }

        is CosmeticRender.Attach -> {
            (bone?.let(::listOf) ?: slots).any { want ->
                bones.any { it.substringBefore('@') == want.substringBefore('@') }
            }
        }

        is CosmeticRender.Composite -> {
            pieces.all { it.matches(bones, slots) }
        }
    }

internal fun CosmeticRender.hasRotation(): Boolean =
    when (this) {
        is CosmeticRender.Part -> false
        is CosmeticRender.Attach -> fit.rotation != Vec3.ZERO
        is CosmeticRender.Composite -> pieces.any { it.hasRotation() }
    }
