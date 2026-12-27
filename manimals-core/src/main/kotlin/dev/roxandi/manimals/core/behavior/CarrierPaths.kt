package dev.roxandi.manimals.core.behavior

import com.destroystokyo.paper.entity.Pathfinder
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NavigationLimits
import dev.roxandi.manimals.api.NavigationMetrics
import dev.roxandi.manimals.api.Navigator
import dev.roxandi.manimals.api.PathResult
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.core.scheduler.regionized
import dev.roxandi.manimals.core.time.RuntimeTimings
import dev.roxandi.manimals.engine.navigation.Waypoint
import org.bukkit.Location
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.util.Vector
import java.util.UUID

internal val MovementClass.airborne get() = this == MovementClass.FLYING || this == MovementClass.HOVER

private fun MovementClass.mode(mob: Mob) =
    when (this) {
        MovementClass.AMPHIBIOUS -> if (mob.isInWater) MovementClass.WATER else MovementClass.GROUND
        else -> this
    }

/** All work is synchronous. Budget reservations never resume an old goal. */
@Suppress("ReturnCount", "LongParameterList")
internal class CarrierPaths(
    private val services: MAnimals,
    val timings: RuntimeTimings? = null,
) {
    private val searches = WorkBudget(NavigationLimits.SEARCHES)
    private val steps = WorkBudget(NavigationLimits.STEPS)
    val steeringSteps get() = steps.served
    private val pushed = mutableMapOf<Mob, MovementClass>()
    val flocks = WorkBudget(NavigationLimits.FLOCKS)

    @Volatile
    var navigator: Navigator = GridNavigator

    @Volatile
    var tick = 0L
        private set

    fun advance(
        now: Long,
        eligible: (UUID) -> Boolean = { true },
    ) {
        // A skipped turn must not coast past the last checked edge.
        for ((mob, mode) in pushed) {
            if (!mob.isValid || mob.passengers.any { it is Player }) continue
            mob.velocity = Vector(0.0, if (mode == MovementClass.GROUND) mob.velocity.y else 0.0, 0.0)
            if (mode.airborne) mob.setGravity(true)
        }
        pushed.clear()
        // A search reservation is usable only if the same animal can steer this tick.
        searches.advance(now, eligible = eligible)
        steps.advance(now, searches.reservations(), eligible)
        flocks.advance(now)
        tick = now
    }

    fun forget(mob: Mob) {
        if (!regionized) pushed.remove(mob)
    }

    fun metrics() =
        NavigationMetrics(
            searches.served,
            steps.deferred + searches.deferred,
            steps.pending + searches.pending,
            flocks.served,
            flocks.deferred,
        )

    fun native(
        brain: Brain,
        target: Location,
        speed: Double,
        travel: Travel,
        valid: () -> Boolean,
    ): PathResult? {
        val mob = brain.body
        val finder = mob.pathfinder
        val goal = target.cell()
        if (!steps.take(tick, mob.uniqueId)) return PathResult.Deferred
        val here = mob.location
        val cached = travel.reusable(tick, goal, null) && finder.hasPath()
        if (!cached && !searches.take(tick, mob.uniqueId)) return PathResult.Deferred
        travel.observe(here)?.let { return it }
        val path = (if (cached) finder.currentPath else finder.findPath(target)) ?: return travel.blocked()
        if (!brain.safe(path)) return travel.blocked()
        if (!valid() || !mob.ready(here, target)) return PathResult.NoPath
        if (!cached) {
            if (!finder.moveTo(path, speed)) return travel.blocked()
            travel.remember(tick, goal)
        }
        return null
    }

    private fun Brain.safe(path: Pathfinder.PathResult): Boolean {
        val points = path.points
        val next = path.nextPointIndex
        if (points.size > NavigationLimits.NODES || next !in points.indices) return false
        return (next until points.size).all {
            val at = points[it]
            body.canTarget(at) && allowsStep(at, services.protection())
        }
    }

    fun steer(
        mob: Mob,
        target: Location,
        speed: Double,
        travel: Travel = Travel(),
        brain: Brain? = null,
        valid: () -> Boolean = { true },
    ): PathResult? {
        if (mob.passengers.any { it is Player } || mob.isLeashed) return PathResult.NoPath
        if (!speed.isFinite() || speed <= 0 || !mob.canTarget(target)) {
            mob.velocity = Vector()
            return PathResult.NoPath
        }
        if (!steps.take(tick, mob.uniqueId)) return PathResult.Deferred
        val spec = brain?.species ?: services.animals().get(mob)?.let { services.species().get(it.species) }
        if (spec == null) return PathResult.NoPath
        return route(mob, target, speed, travel, spec, brain, valid)
    }

    private fun route(
        mob: Mob,
        target: Location,
        speed: Double,
        travel: Travel,
        spec: CompiledSpecies,
        brain: Brain?,
        valid: () -> Boolean,
    ): PathResult? {
        val mode = spec.movement.mode(mob)
        val here = mob.location
        val goal = target.cell()
        val ground = mode == MovementClass.GROUND
        val chosen = navigator
        travel.consume(here)
        val search = travel.next == null || !travel.reusable(tick, goal, chosen)
        if (search && !searches.take(tick, mob.uniqueId)) return PathResult.Deferred
        travel.observe(here)?.let { return it }
        if (search) {
            val start = here.cell().point().let { if (ground) it.copy(y = here.y) else it }
            val planned = chosen.plan(start, goal.point(), ground, terrain(mob, spec, mode, brain))
            travel.remember(tick, goal, chosen, start, planned)
        }
        val next = travel.next ?: return travel.blocked()
        val probe = terrain(mob, spec, mode, brain)
        if (!probe.safe(checkNotNull(travel.from), here, next)) return travel.blocked()
        if (!valid() || chosen !== navigator) return PathResult.NoPath
        if (!mob.ready(here, target)) return PathResult.NoPath
        move(mob, here, next, speed, mode)
        if (!regionized) pushed[mob] = mode
        return null
    }

    private fun terrain(
        mob: Mob,
        spec: CompiledSpecies,
        mode: MovementClass,
        brain: Brain?,
    ): Terrain {
        val size = spec.body as? BodySpec.Carrier
        val ceiling = spec.riding?.flight?.maxHeight ?: mob.world.maxHeight
        val width = maxOf(mob.width, size?.width ?: 0.0)
        val height = maxOf(mob.height, size?.height ?: 0.0)
        return Terrain(mob, mode, width, height, ceiling) {
            brain?.allowsStep(it, services.protection())
                ?: (!mode.airborne || services.protection()?.allowed(ProtectionFlags.FLY, it) != false)
        }
    }

    private fun Mob.ready(
        here: Location,
        target: Location,
    ): Boolean {
        if (!isValid || isDead || location != here) return false
        return canTarget(target) && !isLeashed && passengers.none { it is Player }
    }

    private fun move(
        mob: Mob,
        here: Location,
        next: Waypoint,
        speed: Double,
        mode: MovementClass,
    ) {
        val direction = Vector(next.x + CENTER, next.y, next.z + CENTER).subtract(here.toVector())
        val ground = mode == MovementClass.GROUND
        if (ground) direction.y = 0.0 else mob.fallDistance = 0f
        val length = direction.length()
        if (length > 0) direction.multiply(minOf(speed, length, MAX_SPEED) / length)
        if (direction.x != 0.0 || direction.z != 0.0) mob.setRotation(here.setDirection(direction).yaw, 0f)
        if (ground) direction.y = if (next.y > here.y && mob.isOnGround) JUMP else mob.velocity.y
        if (mode.airborne) mob.setGravity(false)
        mob.velocity = direction
    }

    private companion object {
        const val JUMP = 0.42
        const val MAX_SPEED = 0.5
    }
}
