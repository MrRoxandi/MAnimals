package dev.roxandi.manimals.modules.cosmetics.domain

import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticReasons
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.engine.model.BoneSize
import dev.roxandi.manimals.engine.model.BoneTagParser
import dev.roxandi.manimals.engine.model.ParsedBone

/** What the lookup of a render found for a species (R-COS-04). */
internal sealed interface Lookup {
    data class Found(
        val render: CosmeticRender,
    ) : Lookup

    /** A `~` was met: the cosmetic cannot be worn here. */
    data object Forbidden : Lookup

    /** No level has a render. */
    data object Missing : Lookup
}

/**
 * The render of [cosmetic] for a species: the skin of the animal, then the species, then its templates, nearest first,
 * then the default. The first level that names the species wins; a `null` render on it stops the search. [skin] is
 * the renders that the skin gives, by cosmetic id.
 */
internal fun lookup(
    cosmetic: Cosmetic,
    species: String,
    templates: List<String>,
    skin: Map<String, CosmeticRender?> = emptyMap(),
): Lookup {
    val levels =
        listOf(skin.has(cosmetic.id)) +
            listOf(cosmetic.species.has(species)) +
            templates.map { cosmetic.templates.has(it) } +
            listOf(cosmetic.default to cosmetic.hasDefault)
    val hit = levels.firstOrNull { it.second } ?: return Lookup.Missing
    return hit.first?.let(Lookup::Found) ?: Lookup.Forbidden
}

private fun Map<String, CosmeticRender?>.has(key: String): Pair<CosmeticRender?, Boolean> =
    this[key] to containsKey(key)

/** The bones a render needs in the model: `part#<part>` for a part, the named bone of an attachment. */
internal fun bonesOf(render: CosmeticRender): List<String> =
    when (render) {
        is CosmeticRender.Part -> listOf("part#${render.part}")
        is CosmeticRender.Attach -> listOfNotNull(render.bone)
        is CosmeticRender.Composite -> render.pieces.flatMap(::bonesOf)
    }

/** Whether the model has [need]; a size suffix does not matter (`cos#head` is `cos#head@large`). */
internal fun hasBone(
    need: String,
    bones: Collection<String>,
): Boolean = bones.any { it == need || it.substringBefore('@') == need.substringBefore('@') }

/** Whether the model lacks a bone that [render] needs. */
internal fun lacksBone(
    render: CosmeticRender,
    bones: Collection<String>,
): Boolean = bonesOf(render).any { !hasBone(it, bones) }

/** Whether the render hangs a separate model on the animal, which counts against `max_attached`. */
internal fun attaches(render: CosmeticRender): Int =
    when (render) {
        is CosmeticRender.Part -> 0
        is CosmeticRender.Attach -> 1
        is CosmeticRender.Composite -> render.pieces.sumOf(::attaches)
    }

/** The size that the bone name asks for, or null (R-COS-06). */
internal fun sizeOf(bone: String): BoneSize? = (BoneTagParser.parse(bone) as? ParsedBone.Tagged)?.size

/**
 * The size to use for [wanted] among the [available] ones: the same, else the nearest smaller, else the nearest
 * larger (R-COS-06). Null when nothing is available.
 */
internal fun pickSize(
    wanted: BoneSize,
    available: Set<BoneSize>,
): BoneSize? =
    when {
        wanted in available -> {
            wanted
        }

        else -> {
            BoneSize.entries
                .filter { it < wanted && it in available }
                .maxOrNull() ?: BoneSize.entries.filter { it > wanted && it in available }.minOrNull()
        }
    }

/** What decides whether an item goes on (R-COS-05). */
internal data class Fitting(
    val lookup: Lookup,
    val lacksBone: Boolean,
    val stage: String?,
    val requiresStage: String?,
    val slotKnown: Boolean,
    val slotMax: Int,
    val occupied: Int,
    val conflicts: Boolean,
    val attached: Int,
    val adds: Int,
    val maxAttached: Int?,
)

/** The reason from [CosmeticReasons] that the item cannot go on, or null (R-COS-05, in this order). */
internal fun refusal(fit: Fitting): String? =
    when {
        fit.lookup !is Lookup.Found -> CosmeticReasons.NO_RENDER
        fit.lacksBone -> CosmeticReasons.NO_BONE
        fit.requiresStage != null && fit.requiresStage != fit.stage -> CosmeticReasons.STAGE
        !fit.slotKnown -> CosmeticReasons.NO_SLOT
        fit.conflicts -> CosmeticReasons.CONFLICT
        fit.occupied >= fit.slotMax -> CosmeticReasons.SLOT_FULL
        fit.maxAttached != null && fit.attached + fit.adds > fit.maxAttached -> CosmeticReasons.TOO_MANY
        else -> null
    }
