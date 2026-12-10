package dev.roxandi.manimals.modules.products.domain

import kotlin.math.roundToLong

/**
 * R-LIFE-04: an old animal gives its products less often. The period of a timer is divided by the share of the
 * productivity of the species, so a share of 0.5 takes twice as long and a share of 1 keeps the period.
 */
public object Productivity {
    /**
     * The period of [every] game ticks at the share [share] of R-LIFE-04. A share of zero or less turns the product
     * off, which is null.
     */
    public fun period(
        every: Long,
        share: Double,
    ): Long? {
        if (share <= 0) return null
        return (every / share).roundToLong().coerceAtLeast(1)
    }
}
