package dev.roxandi.manimals.modules.genetics.domain

import dev.roxandi.manimals.engine.emotion.Personality
import dev.roxandi.manimals.engine.random.RandomSource

/**
 * R-PERS-02: each axis is the mean of the parents times the inheritance plus a wild roll for the rest. The wild roll is
 * the one of an animal without parents, so both share one distribution.
 */
public fun inheritedPersonality(
    axes: Collection<String>,
    means: Map<String, Double>,
    mother: Map<String, Double>,
    father: Map<String, Double>,
    random: RandomSource,
    rules: GeneticsRules = GeneticsRules(),
): Map<String, Double> {
    val wild = Personality.roll(means, rules.personalitySpread, random, axes)
    return wild.mapValues { (axis, roll) ->
        val parents = listOfNotNull(mother[axis], father[axis])
        val value =
            if (parents.isEmpty()) {
                roll
            } else {
                parents.average() * rules.personalityInheritance + roll * (1 - rules.personalityInheritance)
            }
        value.coerceIn(0.0, 1.0)
    }
}
