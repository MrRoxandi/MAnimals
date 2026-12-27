package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Cell
import dev.roxandi.manimals.api.Navigator
import dev.roxandi.manimals.api.PathResult
import dev.roxandi.manimals.engine.navigation.Waypoint
import org.bukkit.Location
import kotlin.math.abs

/** Cached geometry and recovery belong to one run, never to the UUID of an animal or owner. */
internal class Travel {
    private var position: Location? = null
    private var still = 0
    private var failures = 0
    private var planned = Long.MIN_VALUE
    private var destination: Cell? = null
    private var selected: Navigator? = null
    private val steps = ArrayDeque<Waypoint>()
    var from: Waypoint? = null
        private set
    val next get() = steps.firstOrNull()

    fun observe(here: Location): PathResult? {
        val last = position
        if (last == null || last.world != here.world || here.distanceSquared(last) >= PROGRESS_SQUARED) {
            if (last == null || last.world != here.world || here.distanceSquared(last) > MAX_JUMP_SQUARED) reset()
            position = here.clone()
            still = 0
            failures = 0
        } else if (++still >= STALLED) {
            return blocked()
        }
        return null
    }

    fun blocked(): PathResult {
        discard()
        still = 0
        return if (++failures >= ATTEMPTS) PathResult.NoPath else PathResult.Blocked
    }

    fun reset() {
        discard()
        position = null
        failures = 0
        still = 0
    }

    private fun discard() {
        destination = null
        selected = null
        steps.clear()
        from = null
    }

    fun reusable(
        now: Long,
        goal: Cell,
        navigator: Navigator?,
    ) = destination == goal && navigator === selected && now - planned < REFRESH

    fun remember(
        now: Long,
        goal: Cell,
        navigator: Navigator? = null,
        start: Waypoint? = null,
        route: List<Waypoint> = emptyList(),
    ) {
        planned = now
        destination = goal
        selected = navigator
        from = start
        steps.clear()
        steps.addAll(route)
    }

    fun consume(here: Location) {
        val point = next ?: return
        if (abs(here.x - point.x - CENTER) <= TOLERANCE &&
            abs(here.z - point.z - CENTER) <= TOLERANCE &&
            abs(here.y - point.y) <= TOLERANCE
        ) {
            from = steps.removeFirst()
        }
    }

    private companion object {
        const val PROGRESS_SQUARED = 0.0625
        const val MAX_JUMP_SQUARED = 4.0
        const val TOLERANCE = 0.1
        const val REFRESH = 20L
        const val STALLED = 20
        const val ATTEMPTS = 3
    }
}
