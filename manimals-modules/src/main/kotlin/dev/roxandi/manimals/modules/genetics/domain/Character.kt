package dev.roxandi.manimals.modules.genetics.domain

import dev.roxandi.manimals.engine.random.RandomSource

// The middle of a character axis that a species does not set.
private const val MIDDLE = 0.5

/** R-PERS-02: each axis is the mean of the parents times the inheritance plus a wild roll for the rest. */
public fun inheritedPersonality(
    axes: Collection<String>,
    means: Map<String, Double>,
    mother: Map<String, Double>,
    father: Map<String, Double>,
    random: RandomSource,
    rules: GeneticsRules = GeneticsRules(),
): Map<String, Double> =
    axes.associateWith { axis ->
        val mean = means[axis] ?: MIDDLE
        val wild = mean + (random.nextDouble() * 2 - 1) * rules.personalitySpread
        val parents = listOfNotNull(mother[axis], father[axis])
        val value =
            if (parents.isEmpty()) {
                wild
            } else {
                parents.average() * rules.personalityInheritance + wild * (1 - rules.personalityInheritance)
            }
        value.coerceIn(0.0, 1.0)
    }
