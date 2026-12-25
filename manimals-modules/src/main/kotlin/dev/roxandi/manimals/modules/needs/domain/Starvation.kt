package dev.roxandi.manimals.modules.needs.domain

/** The numbers of weight and starvation (R-NEED-03, R-NEED-04); the defaults of the needs module. */
public data class WeightRules(
    /** Weight lost per game day while hunger is at zero (R-NEED-03), as a share of the best weight. */
    public val lossPerDay: Double = DEFAULT_LOSS_PER_DAY,
    /** The lowest weight; at it the health goes instead (R-NEED-03). */
    public val minimum: Double = DEFAULT_MINIMUM,
    /** Health lost per hour at the lowest weight and no food, in health points (R-NEED-03). */
    public val starveDamagePerHour: Double = DEFAULT_STARVE_DAMAGE,
    /** Health lost per hour without water, in health points (R-NEED-04); more than hunger. */
    public val thirstDamagePerHour: Double = DEFAULT_THIRST_DAMAGE,
    /** The multiplier of the preset on every damage (R-PRE-01). */
    public val mortality: Double = 1.0,
) {
    public companion object {
        public const val DEFAULT_LOSS_PER_DAY: Double = 0.2
        public const val DEFAULT_MINIMUM: Double = 0.5
        public const val DEFAULT_STARVE_DAMAGE: Double = 1.0
        public const val DEFAULT_THIRST_DAMAGE: Double = 2.0
    }
}

/** The weight after one turn and the damage hunger and thirst did to the animal. */
public data class BodyState(
    public val weight: Double,
    public val damage: Double,
)

/**
 * The chain of R-NEED-03 and R-NEED-04: hunger at zero loses weight down to the minimum, then health; thirst at zero
 * hurts at once. Every step is per game tick, so a catch-up over many ticks gives the same result (R-SIM-06).
 */
public object Starvation {
    /** Real ticks of an hour, for a damage given per hour (R-TIME-02). */
    public const val TICKS_PER_HOUR: Double = 72_000.0

    /** Real ticks of a day, for a weight lost per day (R-TIME-02). */
    public const val TICKS_PER_DAY: Double = 1_728_000.0

    public fun step(
        weight: Double,
        hunger: Double,
        thirst: Double,
        elapsed: Long,
        rules: WeightRules = WeightRules(),
    ): BodyState {
        val hungry = if (hunger <= 0.0) elapsed.toDouble() else 0.0
        val thirsty = if (thirst <= 0.0) elapsed.toDouble() else 0.0
        return losses(weight, hungry, thirsty, rules)
    }

    internal fun losses(
        weight: Double,
        hungryTicks: Double,
        thirstyTicks: Double,
        rules: WeightRules,
    ): BodyState {
        val untilMinimum =
            when {
                weight <= rules.minimum -> 0.0
                rules.lossPerDay == 0.0 -> Double.POSITIVE_INFINITY
                else -> (weight - rules.minimum) * TICKS_PER_DAY / rules.lossPerDay
            }
        // Both intervals end at the end of the turn. Dehydration takes precedence where they overlap.
        val starvingTicks = (hungryTicks - untilMinimum - thirstyTicks).coerceAtLeast(0.0)
        val damage = rules.starveDamagePerHour * starvingTicks + rules.thirstDamagePerHour * thirstyTicks
        return BodyState(
            weight = (weight - rules.lossPerDay * hungryTicks / TICKS_PER_DAY).coerceIn(rules.minimum, 1.0),
            damage = damage / TICKS_PER_HOUR * rules.mortality,
        )
    }
}
