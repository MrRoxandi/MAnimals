package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.engine.emotion.Personality
import dev.roxandi.manimals.engine.random.SeededRandom

// The stream of the seed of an animal that its character is rolled from.
private const val PERSONALITY_STREAM = 2L

/**
 * This animal with a character rolled from its own seed (R-PERS-02). An animal that already has one keeps it, so a
 * character born once does not change when its species gains another mean.
 */
internal fun Individual.withPersonality(
    spec: CompiledSpecies,
    spread: Double,
    axes: Collection<String> = Personality.AXES,
): Individual =
    if (personality.isNotEmpty()) {
        this
    } else {
        copy(
            personality =
                Personality.roll(spec.personality, spread, SeededRandom(seed).stream(PERSONALITY_STREAM), axes),
        )
    }
