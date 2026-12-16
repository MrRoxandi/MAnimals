package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.CompiledBreed
import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.StageSpec
import dev.roxandi.manimals.engine.life.ADULT
import dev.roxandi.manimals.engine.life.Growth
import dev.roxandi.manimals.engine.life.Stage
import dev.roxandi.manimals.engine.life.StageAge

// R-GEN-05: the `size` gene moves the scale of a stage by at most 15 %.
private const val MIN_SIZE = 0.85
private const val MAX_SIZE = 1.15

/** R-GEN-05: the factor the `size` gene of an animal gives the model of its stage; 1 without the gene. */
internal fun sizeScale(genes: Map<String, Gene>): Double =
    ((genes["size"] as? Gene.Number)?.value ?: 1.0).coerceIn(MIN_SIZE, MAX_SIZE)

/** What the body of one animal looks like now: the model, what animates it and how big it is (Q-250). */
internal data class Look(
    val model: String?,
    val animations: Map<String, String>,
    val fallback: Map<String, String>,
    val scale: Double,
    val textures: String? = null,
)

/** The stages of [this] species, as the engine ages an animal through them (R-LIFE-01); null without stages. */
internal fun CompiledSpecies.growth(): Growth? =
    stages.takeIf { it.isNotEmpty() }?.let { list ->
        Growth(list.map { Stage(it.name, it.duration, it.scale) }, startStage())
    }

/**
 * Q-91: a spawned animal starts in the `adult` stage, otherwise in the last stage that has a model, otherwise in
 * the first one.
 */
internal fun CompiledSpecies.startStage(): String? =
    (stages.firstOrNull { it.name == ADULT } ?: stages.lastOrNull { it.model != null } ?: stages.firstOrNull())?.name

/** The stage of [this] species an animal of [age] is in, or null when the species has no stages. */
internal fun CompiledSpecies.stageOf(age: StageAge): StageSpec? = stages.firstOrNull { it.name == age.stage }

/**
 * Q-250: the look of a stage is the one of the breed, then the one of the stage of the species. The animations of a
 * breed add to those of the species and replace the ones of the same name. [scale] is the interpolated one of the
 * species (R-LIFE-02), which a breed may pin for a stage. A species without stages has no model.
 */
internal fun CompiledSpecies.look(
    breed: CompiledBreed?,
    age: StageAge?,
    scale: Double,
    skin: CompiledSkin? = null,
): Look {
    val stage = age?.let(::stageOf)
    // R-SKIN-01: the skin changes the look as a whole, so it comes before the breed.
    val own = stage?.let { skin?.stages?.get(it.name) }
    val inherited = stage?.let { breed?.stages?.get(it.name) }
    return Look(
        model = own?.model ?: inherited?.model ?: stage?.model,
        animations = animations + breed?.animations.orEmpty(),
        fallback = animationFallback + breed?.animationFallback.orEmpty(),
        scale = own?.scale ?: inherited?.scale ?: scale,
        textures = own?.textures,
    )
}
