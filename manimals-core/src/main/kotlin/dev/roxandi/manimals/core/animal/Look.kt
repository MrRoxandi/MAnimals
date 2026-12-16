package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.CompiledBreed
import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.StageAppearance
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
    val roles: Map<String, String> = emptyMap(),
    val pinned: Boolean = false,
)

internal fun Look.playableRoles(available: Set<String>): Map<String, String> =
    roles.mapValues { (role, clip) ->
        val seen = mutableSetOf<String>()
        generateSequence(role) { fallback[it] }
            .takeWhile(seen::add)
            .map { roles[it] ?: it }
            .firstOrNull(available::contains) ?: clip
    }

internal fun CompiledSpecies.variantFor(
    breed: String?,
    genes: Map<String, Gene>,
    roll: Double,
): String? {
    val choices =
        (variants + breeds[breed]?.variants.orEmpty()).values.filter { variant ->
            val rule = variant.gene ?: return@filter true
            val pair = genes[rule.substringBefore('=')] as? Gene.Alleles ?: return@filter false
            val wanted = rule.substringAfter('=')
            wanted == pair.first + pair.second || wanted == pair.second + pair.first
        }
    var left = roll * choices.sumOf { it.weight }
    return choices
        .firstOrNull {
            left -= it.weight
            left < 0
        }?.id
}

private fun Look.overlay(layer: StageAppearance?): Look =
    if (layer == null) {
        this
    } else {
        copy(
            model = layer.model ?: model,
            textures = layer.textures ?: textures,
            scale = layer.scale ?: scale,
            pinned = pinned || layer.scale != null,
            roles = roles + layer.roles,
            fallback = fallback + layer.fallback,
        )
    }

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
    variant: String? = null,
): Look {
    val stage = age?.let(::stageOf)
    val natural = breed?.variants?.get(variant) ?: variants[variant]
    val worn = skin?.takeIf { it.allows(breed?.id) }
    return Look(
        model = stage?.model,
        animations = animations + breed?.animations.orEmpty(),
        fallback = animationFallback + stage?.fallback.orEmpty() + breed?.animationFallback.orEmpty(),
        scale = scale,
        textures = stage?.textures,
        roles = profile?.roles.orEmpty() + stage?.roles.orEmpty() + breed?.roles.orEmpty(),
    ).overlay(breed?.stages?.get(stage?.name))
        .overlay(natural?.stages?.get("*"))
        .overlay(natural?.stages?.get(stage?.name))
        .overlay(worn?.stages?.get("*"))
        .overlay(worn?.stages?.get(stage?.name))
}
