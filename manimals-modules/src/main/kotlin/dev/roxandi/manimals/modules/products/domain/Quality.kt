package dev.roxandi.manimals.modules.products.domain

import kotlin.math.roundToInt

/** The lowest quality of a product (R-PRD-03). */
public const val MIN_QUALITY: Int = 1

/** The highest quality of a product (R-PRD-03). */
public const val MAX_QUALITY: Int = 5

/**
 * The weights of the quality formula (R-PRD-03). These are the defaults of `products.quality`: the sum of the weights
 * is meant to be 1, and the score is kept in 0…1 whatever they are.
 */
public data class QualityWeights(
    public val satisfaction: Double = 0.5,
    public val comfort: Double = 0.3,
    public val yield: Double = 0.2,
)

/** What a product is made of (R-PRD-03). Every value is a share, so the formula never sees the units of the needs. */
public data class QualityInput(
    /** The average satisfaction of the needs over the period, 0…100 (R-NEED-02). */
    public val satisfaction: Double,
    /** The satisfaction of comfort, 0…100 (R-NEED-07). */
    public val comfort: Double,
    /** Where the `yield` gene of the animal lies within the bounds of its species, 0…1 (R-SPC-01). */
    public val yield: Double,
    /** The share of the prime age, 0…1: an old animal scales its products down (R-LIFE-04). */
    public val age: Double,
)

/** The quality formula of a product, 1…5 (R-PRD-03). */
public object ProductQuality {
    /**
     * The quality of a product: the weighted share of the inputs, scaled by the age, mapped to 1…5 and rounded to the
     * nearest step. Zero inputs give 1; the best inputs give 5.
     */
    public fun of(
        input: QualityInput,
        weights: QualityWeights = QualityWeights(),
    ): Int {
        val score =
            (
                weights.satisfaction * percent(input.satisfaction) +
                    weights.comfort * percent(input.comfort) +
                    weights.yield * share(input.yield)
            ) * share(input.age)
        return MIN_QUALITY + (share(score) * (MAX_QUALITY - MIN_QUALITY)).roundToInt()
    }

    private fun percent(value: Double): Double = share(value / PERCENT)

    private fun share(value: Double): Double = value.coerceIn(0.0, 1.0)

    private const val PERCENT = 100.0
}
