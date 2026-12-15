package dev.roxandi.manimals.modules.genetics.domain

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.engine.emotion.Personality
import dev.roxandi.manimals.engine.random.RandomSource
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.engine.random.wildRoll
import kotlin.math.roundToLong

// The streams of the seed of the parents a newborn rolls its traits and character from.
private const val TRAITS_STREAM = 10L
private const val PERSONALITY_STREAM = 11L

/** The numbers of R-GEN-04 and R-PERS-02; a server changes them with `traits:` and `personality:` of `config.yml`. */
public data class GeneticsRules(
    /** The multiplier of the chance of a trait one of the parents has (R-GEN-04). */
    public val inheritMult: Double = DEFAULT_INHERIT_MULT,
    /** No chance of a trait goes above this (R-GEN-04). */
    public val maxChance: Double = DEFAULT_MAX_CHANCE,
    /** The share of the parents in an axis of a newborn (R-PERS-02). */
    public val personalityInheritance: Double = DEFAULT_INHERITANCE,
    /** The spread of a wild roll of an axis around the mean of the species (R-PERS-02). */
    public val personalitySpread: Double = Personality.DEFAULT_SPREAD,
) {
    public companion object {
        /** The default of `traits.inherit_mult` in DOMAIN R-GEN-04. */
        public const val DEFAULT_INHERIT_MULT: Double = 5.0

        public const val DEFAULT_MAX_CHANCE: Double = 1.0

        // TODO(Q-260): DOMAIN names `personality.inheritance` but gives no default; half from each side keeps it fair.
        public const val DEFAULT_INHERITANCE: Double = 0.5
    }
}

/**
 * The newborn of [mother] and [father] of [species]: every gene from both parents with its mutation, the traits that
 * fell to it and its character (R-GEN-01, R-GEN-02, R-GEN-04, R-PERS-02). [axes] are the character axes of the
 * server. One [seed] gives the same newborn every time.
 */
public fun cross(
    species: CompiledSpecies,
    mother: Animal,
    father: Animal,
    seed: Long,
    axes: Collection<String>,
    rules: GeneticsRules = GeneticsRules(),
): Offspring {
    val random = SeededRandom(seed)
    val genes =
        species.genes.mapValues { (name, spec) ->
            inheritGene(spec, mother.genes[name], father.genes[name], random.stream(name.hashCode().toLong()))
        }
    return Offspring(
        genes = genes,
        traits = inheritedTraits(species.traits, mother.traits, father.traits, random.stream(TRAITS_STREAM), rules),
        personality =
            inheritedPersonality(
                axes,
                species.personality,
                mother.personality,
                father.personality,
                random.stream(PERSONALITY_STREAM),
                rules,
            ),
    )
}

/** One gene of a newborn; a gene a parent lacks is rolled as if the animal had no parents (Q-76). */
public fun inheritGene(
    spec: GeneSpec,
    mother: Gene?,
    father: Gene?,
    random: RandomSource,
): Gene =
    when (spec) {
        is GeneSpec.Range -> {
            Gene.Number(
                inheritedNumber(spec, (mother as? Gene.Number)?.value, (father as? Gene.Number)?.value, random),
            )
        }

        is GeneSpec.Alleles -> {
            inheritedAlleles(spec, mother as? Gene.Alleles, father as? Gene.Alleles, random)
        }
    }

/** R-GEN-01: the mean of the parents plus a uniform mutation, kept inside the bounds of the gene. */
public fun inheritedNumber(
    spec: GeneSpec.Range,
    mother: Double?,
    father: Double?,
    random: RandomSource,
): Double {
    val parents = listOfNotNull(mother, father)
    val value =
        if (parents.isEmpty()) {
            wildNumber(spec, null, random)
        } else {
            val mutation = (random.nextDouble() * 2 - 1) * spec.mutation
            finish(spec, parents.average() + mutation)
        }
    return value
}

/** R-GEN-06: a uniform roll inside the bounds, or `normal(mean, sd)` when a breed mean and a spread are set. */
public fun wildNumber(
    spec: GeneSpec.Range,
    mean: Double?,
    random: RandomSource,
): Double = finish(spec, wildRoll(spec.min, spec.max, mean, spec.sd, random))

/** R-GEN-02: one random allele from each parent. */
public fun inheritedAlleles(
    spec: GeneSpec.Alleles,
    mother: Gene.Alleles?,
    father: Gene.Alleles?,
    random: RandomSource,
): Gene.Alleles = Gene.Alleles(allele(spec, mother, random), allele(spec, father, random))

/**
 * R-GEN-02: the allele the animal shows: the one that stands earlier in the dominance order of the species. A
 * recessive allele is seen only when both alleles are it.
 */
public fun phenotype(
    gene: Gene.Alleles,
    spec: GeneSpec.Alleles,
): String = listOf(gene.first, gene.second).minByOrNull { alleleRank(it, spec) } ?: gene.first

/** One allele: a random one of the parent, or of the species when the parent has no such gene. */
private fun allele(
    spec: GeneSpec.Alleles,
    parent: Gene.Alleles?,
    random: RandomSource,
): String =
    parent
        ?.let { if (random.nextInt(2) == 0) it.first else it.second }
        ?.takeIf { it in spec.alleles } ?: spec.alleles[random.nextInt(spec.alleles.size)]

private fun alleleRank(
    allele: String,
    spec: GeneSpec.Alleles,
): Int = spec.alleles.indexOf(allele).takeIf { it >= 0 } ?: spec.alleles.size

private fun finish(
    spec: GeneSpec.Range,
    value: Double,
): Double {
    val kept = value.coerceIn(spec.min, spec.max)
    return if (spec.isDuration) kept.roundToLong().toDouble() else kept
}
