package dev.roxandi.manimals.modules.riding.domain

import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideReasons
import kotlin.math.cos
import kotlin.math.sin

internal const val WALK = "walk"
internal const val TROT = "trot"
internal const val GALLOP = "gallop"

/** What the rules need to know to let a player sit on an animal (R-RIDE-03, R-LIFE-04). */
internal data class MountCheck(
    val rideable: Boolean,
    val grownUp: Boolean,
    val mayRide: Boolean,
    /** The region lets the animal be ridden here (`manimals-ride`, R-RIDE-03). */
    val regionOpen: Boolean,
    val trust: Double,
    val minTrust: Double,
    val saddled: Boolean,
    val seatFree: Boolean,
)

/** Why the player may not sit on the animal, or null; the first reason that holds. */
internal fun refusal(check: MountCheck): String? =
    when {
        !check.rideable -> RideReasons.NOT_RIDEABLE
        !check.grownUp -> RideReasons.TOO_YOUNG
        !check.mayRide -> RideReasons.NOT_ALLOWED
        !check.regionOpen -> RideReasons.REGION
        check.trust < check.minTrust -> RideReasons.NO_TRUST
        !check.saddled -> RideReasons.NO_SADDLE
        !check.seatFree -> RideReasons.FULL
        else -> null
    }

/** Whether everything in [requires] is [worn]. */
internal fun saddled(
    requires: Set<String>,
    worn: Collection<String>,
): Boolean = requires.all { it in worn }

/** The gait an input asks for (R-RIDE-05); null when the rider stands still. A tired animal does not gallop. */
internal fun gaitOf(
    input: RideInput,
    exhausted: Boolean,
): String? =
    when {
        input.forward > 0.0 && exhausted -> WALK
        input.forward > 0.0 && input.sprint -> GALLOP
        input.forward > 0.0 -> TROT
        input.forward < 0.0 || input.strafe != 0.0 -> WALK
        else -> null
    }

/** The speed of [gait] in blocks per tick: its share of the [top] speed (the gene `speed`); 0 for no gait. */
internal fun targetSpeed(
    top: Double,
    gaits: Map<String, Double>,
    gait: String?,
    backwards: Boolean,
): Double {
    val speed = top * (gait?.let { gaits[it] } ?: 0.0)
    return if (backwards) -speed * BACK_SHARE else speed
}

private const val BACK_SHARE = 0.5

/** One tick of speed [current] towards [target]: it speeds up by [accel] and slows down by [brake]. */
internal fun stepSpeed(
    current: Double,
    target: Double,
    accel: Double,
    brake: Double,
): Double =
    when {
        target > current -> minOf(target, current + accel)
        target < current -> maxOf(target, current - brake)
        else -> current
    }

/** The heading in degrees after one tick of asking to turn to the left by [strafe] (-1…1), [rate] degrees at most. */
internal fun stepYaw(
    yaw: Double,
    strafe: Double,
    rate: Double,
): Double = (yaw - strafe.coerceIn(-1.0, 1.0) * rate) % FULL_TURN

private const val FULL_TURN = 360.0

/** The step on the ground x and z of an animal that faces [yaw] degrees and goes at [speed]; Minecraft's heading. */
internal fun heading(
    yaw: Double,
    speed: Double,
): Pair<Double, Double> {
    val radians = Math.toRadians(yaw)
    return -sin(radians) * speed to cos(radians) * speed
}

/** The stamina of a mount: its [value] and whether it ran out and has not rested enough yet. */
internal data class Stamina(
    val value: Double,
    val exhausted: Boolean = false,
)

/**
 * R-RIDE-04: a gallop spends [drain] a tick, anything else gives back [recover] (a standing animal [rest] times as
 * much). At zero the animal is exhausted and does not gallop until it has [resume] of its [max] again.
 */
@Suppress("LongParameterList")
internal fun stepStamina(
    state: Stamina,
    max: Double,
    gait: String?,
    drain: Double,
    recover: Double,
    rest: Double,
    resume: Double,
): Stamina {
    val spent = gait == GALLOP && !state.exhausted
    val change =
        when {
            spent -> -drain
            gait == null -> recover * rest
            else -> recover
        }
    val value = (state.value + change).coerceIn(0.0, max)
    val exhausted = if (state.exhausted) value < max * resume else value <= 0.0
    return Stamina(value, exhausted)
}

/** The upward speed of a jump of the gene `jump` (R-RIDE-05), in blocks per tick. */
internal fun jumpPower(gene: Double): Double = JUMP_BASE + gene.coerceAtLeast(0.0) * JUMP_PER_GENE

private const val JUMP_BASE = 0.2
private const val JUMP_PER_GENE = 0.45
