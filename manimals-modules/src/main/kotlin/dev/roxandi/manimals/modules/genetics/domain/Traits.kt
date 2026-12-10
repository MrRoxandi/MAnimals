package dev.roxandi.manimals.modules.genetics.domain

import dev.roxandi.manimals.api.TraitSpec
import dev.roxandi.manimals.engine.random.RandomSource

/** R-GEN-04: each trait of [traits] falls with its chance, raised when one of the parents has it. */
public fun inheritedTraits(
    traits: Map<String, TraitSpec>,
    mother: Set<String>,
    father: Set<String>,
    random: RandomSource,
    rules: GeneticsRules = GeneticsRules(),
): Set<String> =
    traits.values
        .mapNotNull { trait ->
            val chance = chanceOf(trait, trait.id in mother || trait.id in father, rules)
            trait.id.takeIf { random.nextDouble() < chance }
        }.toSet()

private fun chanceOf(
    trait: TraitSpec,
    inherited: Boolean,
    rules: GeneticsRules,
): Double = if (inherited) (trait.chance * rules.inheritMult).coerceAtMost(rules.maxChance) else trait.chance
