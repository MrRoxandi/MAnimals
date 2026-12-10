package dev.roxandi.manimals.engine.random

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

// A zero would take the logarithm to infinity; the smallest uniform keeps the result finite.
private const val LEAST_UNIFORM = 1e-12

// The factor of the Box-Muller transform.
private const val NORMAL_FACTOR = 2.0

/** A normal number with mean 0 and spread 1, from two uniforms of this source (Box-Muller). */
fun RandomSource.nextGaussian(): Double {
    val first = nextDouble().coerceAtLeast(LEAST_UNIFORM)
    val second = nextDouble()
    return sqrt(-NORMAL_FACTOR * ln(first)) * cos(NORMAL_FACTOR * PI * second)
}

/**
 * R-GEN-06: a number gene of an animal without parents: `normal(mean, sd)` when a breed [mean] and a spread [sd] are
 * both set, otherwise uniform in [min]…[max]; the result is kept inside the bounds.
 */
fun wildRoll(
    min: Double,
    max: Double,
    mean: Double?,
    sd: Double,
    random: RandomSource,
): Double {
    val value =
        if (mean != null && sd > 0) {
            mean + random.nextGaussian() * sd
        } else {
            min + random.nextDouble() * (max - min)
        }
    return value.coerceIn(min, max)
}
