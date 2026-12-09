package dev.roxandi.manimals.modules.products.domain

import kotlin.math.floor

/** The wool of a sheep and its shearing (R-PRD-03: wool growth and the action that takes it). */
public object Wool {
    // TODO(Q-246): wool growth has no source in the content yet; the module does not grow or shear wool.

    /** The length after [elapsed] game ticks of growth at [ratePerTick] blocks of wool per tick; never negative. */
    public fun grow(
        length: Double,
        ratePerTick: Double,
        elapsed: Long,
    ): Double = (length + ratePerTick * elapsed).coerceAtLeast(0.0)

    /** The number of wool items a shearing of [length] gives: one per whole unit of length. */
    public fun items(length: Double): Int = floor(length.coerceAtLeast(0.0)).toInt()
}
