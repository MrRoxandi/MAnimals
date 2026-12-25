package dev.roxandi.manimals.modules.needs.domain

/** The satisfaction of a need runs from 0 (critical) to 100 (fully satisfied). */
public const val FULL_SATISFACTION: Double = 100.0

/** A threshold repeated only after the need rose above it by this much (R-NEED-08, default 5). */
public const val DEFAULT_HYSTERESIS: Double = 5.0

/** The standard needs and their ids in the `manimals` namespace. */
public object NeedIds {
    public const val HUNGER: String = "hunger"
    public const val THIRST: String = "thirst"
    public const val ENERGY: String = "energy"
    public const val SOCIAL: String = "social"
    public const val COMFORT: String = "comfort"

    /** Every standard need, in the order a card shows them. */
    public val ALL: List<String> = listOf(HUNGER, THIRST, ENERGY, SOCIAL, COMFORT)
}

/**
 * What multiplies the decay of a need (R-NEED-01): how hard the animal works, the season and the realism preset.
 * The preset multiplier is applied once here, never again in the formula of a need (R-PRE-01).
 */
public data class NeedFactors(
    /** Running, flying and pregnancy speed the decay up (R-NEED-01). */
    public val activity: Double = 1.0,
    /** Comes from a `SeasonProvider`; 1 while there is none (R-BRG-02). */
    public val season: Double = 1.0,
    /** The realism preset (R-PRE-01). */
    public val preset: Double = 1.0,
) {
    /** The whole multiplier of one decay step. */
    public val total: Double get() = activity * season * preset
}

/** How fast one need falls (R-NEED-01). */
public object NeedDecay {
    internal fun emptyTicks(
        current: Double,
        rate: Double,
        elapsed: Long,
    ): Double =
        when {
            current <= 0.0 -> elapsed.toDouble()
            rate <= 0.0 -> 0.0
            else -> (elapsed - current / rate).coerceAtLeast(0.0)
        }

    /**
     * The satisfaction of a need after [elapsed] game ticks, starting from [current] and falling [decay] points per
     * game tick multiplied by [factors]. The result is kept in 0…100. A linear step is what makes a catch-up over
     * [elapsed] ticks equal to that many single ticks (R-SIM-06).
     */
    public fun step(
        current: Double,
        decay: Double,
        elapsed: Long,
        factors: NeedFactors = NeedFactors(),
    ): Double {
        val lost = decay * factors.total * elapsed
        return (current - lost).coerceIn(0.0, FULL_SATISFACTION)
    }
}

/** How fast one need falls when a species names it without a `decay` (R-NEED-01 defaults). */
public object DefaultDecay {
    /** Ticks of a real hour (R-TIME-02). */
    public const val TICKS_PER_HOUR: Double = 72_000.0

    // The speeds of the standard needs in points per real hour.
    private const val HUNGER_PER_HOUR = 4.0
    private const val THIRST_PER_HOUR = 6.0
    private const val ENERGY_PER_HOUR = 3.0
    private const val SOCIAL_PER_HOUR = 2.0
    private const val COMFORT_PER_HOUR = 2.0

    /** Satisfaction lost per game tick by need [name], or null for a need of an addon. */
    public fun perTick(name: String): Double? =
        when (name) {
            NeedIds.HUNGER -> HUNGER_PER_HOUR / TICKS_PER_HOUR
            NeedIds.THIRST -> THIRST_PER_HOUR / TICKS_PER_HOUR
            NeedIds.ENERGY -> ENERGY_PER_HOUR / TICKS_PER_HOUR
            NeedIds.SOCIAL -> SOCIAL_PER_HOUR / TICKS_PER_HOUR
            NeedIds.COMFORT -> COMFORT_PER_HOUR / TICKS_PER_HOUR
            else -> null
        }
}

/** The thresholds of one need (R-NEED-08): the low and the critical satisfaction. */
public data class NeedThresholds(
    public val low: Double,
    public val critical: Double,
)

/** Whether a need has already sent `need_low` or `need_critical` and waits to rise again (R-NEED-08). */
public data class NeedStatus(
    public val lowArmed: Boolean = true,
    public val criticalArmed: Boolean = true,
)

/** What a turn sends about the thresholds of one need, and the state of the need after it. */
public data class NeedCrossing(
    public val sentLow: Boolean,
    public val sentCritical: Boolean,
    public val status: NeedStatus,
)

/**
 * The thresholds of R-NEED-08. A need that falls below a threshold sends its event once; then it waits until the need
 * rose above the threshold plus the hysteresis (5 by default), so a value that hovers just under a threshold is
 * reported once. A need that is first seen already below a threshold counts as reported: it sends nothing until it
 * has risen and fallen again.
 */
public object Thresholds {
    /** The status of a need seen for the first time at [value]; nothing was sent yet. */
    public fun initial(
        value: Double,
        thresholds: NeedThresholds,
    ): NeedStatus =
        NeedStatus(
            lowArmed = value >= thresholds.low,
            criticalArmed = value >= thresholds.critical,
        )

    /** The events to send when the need of [status] is [value] now. */
    public fun cross(
        status: NeedStatus,
        value: Double,
        thresholds: NeedThresholds,
        hysteresis: Double = DEFAULT_HYSTERESIS,
    ): NeedCrossing {
        val lowArmed = status.lowArmed || value >= thresholds.low + hysteresis
        val criticalArmed = status.criticalArmed || value >= thresholds.critical + hysteresis
        val low = lowArmed && value < thresholds.low
        val critical = criticalArmed && value < thresholds.critical
        return NeedCrossing(
            sentLow = low,
            sentCritical = critical,
            status = NeedStatus(lowArmed && !low, criticalArmed && !critical),
        )
    }
}
