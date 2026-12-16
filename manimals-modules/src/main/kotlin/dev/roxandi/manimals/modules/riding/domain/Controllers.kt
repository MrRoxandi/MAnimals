package dev.roxandi.manimals.modules.riding.domain

import dev.roxandi.manimals.api.MovementController
import dev.roxandi.manimals.api.RideContext
import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideState

internal const val GROUND = "ground"
internal const val HARNESS = "harness"
internal const val LEASH = "leash"

/** Vertical velocity is positive upwards; Paper pitch is positive downwards. */
internal enum class SpatialController : MovementController {
    FLYING,
    HOVER,
    SWIMMING,
    ;

    override fun step(
        state: RideState,
        input: RideInput,
        context: RideContext,
    ): RideState {
        val next = GroundController.step(state, input, context)
        val glide = this == FLYING && context.flight.glide && !context.grounded && input.forward == 0.0
        val up = vertical(state, input, context)
        return next.copy(
            speed = if (glide) state.speed else next.speed,
            vertical = if (this == SWIMMING) up else minOf(up, context.clearance.coerceAtLeast(-context.brake)),
        )
    }

    private fun vertical(
        state: RideState,
        input: RideInput,
        ctx: RideContext,
    ): Double {
        val climb = -kotlin.math.sin(Math.toRadians(ctx.pitch)) * ctx.top
        return when {
            this != SWIMMING && ctx.landing -> -ctx.brake
            input.jump -> ctx.top
            this == SWIMMING -> climb * input.forward
            ctx.grounded -> if (input.sprint && state.speed >= ctx.top) ctx.top else 0.0
            input.forward > 0 && (climb >= 0 || ctx.flight.dive) -> climb
            this == HOVER -> 0.0
            else -> -ctx.brake
        }
    }
}

/** The share of the turn a harness keeps: a cart takes a wide curve (R-RIDE-11). */
private const val WIDE_TURN = 0.4

/** The ground controller: the gait picks the speed, the keys turn (R-RIDE-01, R-RIDE-05). */
internal object GroundController : MovementController {
    override fun step(
        state: RideState,
        input: RideInput,
        context: RideContext,
    ): RideState {
        val target = targetSpeed(context.top, context.gaits, context.gait, context.backwards)
        return RideState(
            stepSpeed(state.speed, target, context.accel, context.brake),
            stepYaw(state.yaw, input.strafe, context.turnRate),
        )
    }
}

/** How much of its own strength a harness leaves: 1 without a load, less as the load outweighs the `draft` gene. */
internal fun pull(
    load: Double,
    draft: Double,
): Double = draft.coerceAtLeast(0.0) / (draft.coerceAtLeast(0.0) + load.coerceAtLeast(0.0)).coerceAtLeast(TINY)

private const val TINY = 1e-9

/** R-RIDE-11: it moves as on the ground, slower and slower to start with a heavy load and in a wide curve. */
internal object HarnessController : MovementController {
    override fun step(
        state: RideState,
        input: RideInput,
        context: RideContext,
    ): RideState {
        val share = pull(context.load, context.draft)
        val target = targetSpeed(context.top, context.gaits, context.gait, context.backwards) * share
        return RideState(
            stepSpeed(state.speed, target, context.accel * share, context.brake),
            stepYaw(state.yaw, input.strafe, context.turnRate * WIDE_TURN),
        )
    }
}

/** The heading one step of [rate] degrees closer to [aim] by the shorter way. */
internal fun turnToward(
    yaw: Double,
    aim: Double,
    rate: Double,
): Double {
    val gap = ((aim - yaw + HALF_TURN) % FULL + FULL) % FULL - HALF_TURN
    return yaw + gap.coerceIn(-rate, rate)
}

private const val HALF_TURN = 180.0
private const val FULL = 360.0

/** A leashed animal follows the holder: it turns to the aim and walks while the context has a gait. */
internal object LeashController : MovementController {
    override fun step(
        state: RideState,
        input: RideInput,
        context: RideContext,
    ): RideState {
        val target = targetSpeed(context.top, context.gaits, context.gait, false)
        return RideState(
            stepSpeed(state.speed, target, context.accel, context.brake),
            context.aim?.let { turnToward(state.yaw, it, context.turnRate) } ?: state.yaw,
        )
    }
}

/**
 * R-RIDE-02: the first of these that names a controller wins: the event, the animal itself (a trait, a cosmetic, an
 * effect), the situation of the species, the breed, the species, then the one of its movement class.
 */
internal fun resolve(
    event: String?,
    individual: String?,
    situation: String?,
    breed: String?,
    species: String?,
    global: String,
): String = listOf(event, individual, situation, breed, species).firstOrNull { !it.isNullOrBlank() } ?: global
