package dev.roxandi.manimals.engine.emotion

import dev.roxandi.manimals.engine.random.RandomSource
import dev.roxandi.manimals.engine.time.TICKS_PER_GAME_DAY
import kotlin.math.abs
import kotlin.math.pow

/** The five axes of character (R-PERS-01). */
public object Personality {
    private const val MIDDLE = 0.5

    /** The axes every animal has; addons add their own to the registry of the API. */
    public val AXES: List<String> = listOf("bravery", "aggression", "sociability", "curiosity", "docility")

    /** The spread of an axis rolled without parents (R-PERS-02). */
    public const val DEFAULT_SPREAD: Double = 0.15

    /** The words of the label of R-PERS-03; `lang/` takes this table over when it is read. */
    public val WORDS: Map<String, String> =
        mapOf(
            "bravery" to "brave",
            "aggression" to "aggressive",
            "sociability" to "friendly",
            "curiosity" to "curious",
            "docility" to "gentle",
        )

    /**
     * The character of a newborn without parents (R-PERS-02): every axis of [axes] is uniform in `mean ± spread` and
     * limited to 0…1. An axis the species does not set has the mean 0.5.
     */
    public fun roll(
        means: Map<String, Double>,
        spread: Double,
        random: RandomSource,
        axes: Collection<String> = AXES,
    ): Map<String, Double> =
        axes.associateWith { axis ->
            val mean = means[axis] ?: MIDDLE
            (mean + (random.nextDouble() * 2 - 1) * spread).coerceIn(0.0, 1.0)
        }

    /**
     * The label of R-PERS-03: the two axes furthest from 0.5, as the words of [words] joined by [joiner]. The label of
     * an animal without a character is null.
     */
    public fun label(
        values: Map<String, Double>,
        words: Map<String, String> = WORDS,
        joiner: String = " and ",
    ): String? {
        if (values.isEmpty()) return null
        return values.keys
            .sortedWith(compareByDescending<String> { abs(values.getValue(it) - MIDDLE) }.thenBy { it })
            .take(2)
            .joinToString(joiner) { words[it] ?: it }
    }
}

/**
 * The emotions of one animal: the strength of each by name and the tick it was last changed, from which the decay of
 * R-EMO-01 is counted.
 */
public data class EmotionState(
    public val strengths: Map<String, Double> = emptyMap(),
    public val at: Long = 0,
)

/**
 * The `personality` and `emotions` sections of `config.yml`. A half-life is a duration in ticks; an emotion that is
 * not listed halves in [DEFAULT_HALF_LIFE].
 */
public data class MoodSettings(
    /** The spread of an axis rolled for a newborn (R-PERS-02). */
    public val personalitySpread: Double = Personality.DEFAULT_SPREAD,
    /** An emotion weaker than this is not the leading one (R-EMO-02). */
    public val emotionThreshold: Double = 0.2,
    /** Per emotion; `longing` takes a game day (R-EMO-01). */
    public val halfLives: Map<String, Long> = mapOf("longing" to TICKS_PER_GAME_DAY),
    // TODO(Q-114): the defaults of `panic.threshold` and `panic.bravery_max` are not in DOMAIN.
    // Fear above this may turn into panic for a coward (R-EMO-05).
    public val panicThreshold: Double = 0.8,
    /** A character with bravery at or above this never panics (R-EMO-05). */
    public val panicBraveryMax: Double = 0.3,
) {
    /** The half-life of [type] in ticks. */
    public fun halfLife(type: String): Long = halfLives[type] ?: DEFAULT_HALF_LIFE

    public companion object {
        /** 30 seconds (R-EMO-01). */
        public const val DEFAULT_HALF_LIFE: Long = 600
    }
}

/** The rules of emotions (R-EMO-01 … R-EMO-05). */
public class Emotions(
    private val settings: MoodSettings = MoodSettings(),
) {
    /** The strength of [type] at [now]; 0 for an unknown emotion. */
    public fun strength(
        state: EmotionState,
        type: String,
        now: Long,
    ): Double = decayed(state, now).strengths[type] ?: 0.0

    /** [state] with every strength decayed to [now] (R-EMO-01). */
    public fun decayed(
        state: EmotionState,
        now: Long,
    ): EmotionState {
        val elapsed = now - state.at
        if (elapsed <= 0) return state
        return EmotionState(
            strengths =
                state.strengths.mapValues { (type, strength) ->
                    decay(strength, elapsed, settings.halfLife(type))
                },
            at = now,
        )
    }

    /** [state] with [amount] added to [type] at [now], every strength kept in 0…1; a negative amount calms. */
    public fun add(
        state: EmotionState,
        type: String,
        amount: Double,
        now: Long,
    ): EmotionState {
        val current = decayed(state, now).strengths
        val strength = ((current[type] ?: 0.0) + amount).coerceIn(0.0, 1.0)
        return EmotionState((current - type) + (type to strength), now)
    }

    /**
     * The leading emotion at [now] (R-EMO-02): the strongest above [MoodSettings.emotionThreshold], the first by name
     * on a tie, or `calm` when every emotion is weaker. A coward in fear above the panic threshold leads with `panic`
     * instead (R-EMO-05); a character with bravery at or above the limit never panics.
     */
    public fun leading(
        state: EmotionState,
        bravery: Double,
        now: Long,
    ): String {
        val strengths = decayed(state, now).strengths
        val canPanic = bravery < settings.panicBraveryMax
        if (canPanic && (strengths["fear"] ?: 0.0) > settings.panicThreshold) {
            return "panic"
        }
        return strengths.entries
            .filter { it.value > settings.emotionThreshold && (canPanic || it.key != "panic") }
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .firstOrNull()
            ?.key
            ?: "calm"
    }

    private fun decay(
        strength: Double,
        elapsed: Long,
        halfLife: Long,
    ): Double {
        val left =
            when {
                strength <= 0 -> 0.0
                halfLife <= 0 -> strength
                else -> strength * HALF.pow(elapsed.toDouble() / halfLife)
            }
        return if (left < SMALLEST) 0.0 else left
    }

    private companion object {
        private const val HALF = 0.5

        /** Below this the exponent has all but reached 0. */
        private const val SMALLEST = 1e-6
    }
}
