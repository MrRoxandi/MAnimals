package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.Herd
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.scheduler.regionized
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.time.GameClock
import org.bukkit.Location
import org.bukkit.entity.Entity
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor

internal const val MAX_FLOCK_SIZE = 16
private const val MAX_SCANS = 128

private data class Cell(
    val world: UUID,
    val species: String,
    val x: Int,
    val z: Int,
)

internal fun Entity.local(): Boolean = if (regionized) server.isOwnedByCurrentRegion(this) else server.isPrimaryThread

internal class Flock(
    val tick: Long,
    val members: Set<Brain>,
) {
    var warnedAt = Long.MIN_VALUE
}

internal class Flocks(
    private val brainOf: (Entity) -> Brain?,
    private val targeters: Targeters,
    private val scheduler: AnimalScheduler,
    private val clock: GameClock,
    private val current: (Brain) -> Animal,
) {
    private val cells = ConcurrentHashMap<Cell, MutableSet<Brain>>()
    private val positions = ConcurrentHashMap<Brain, Cell>()

    fun index(brain: Brain) {
        if (!brain.awake || "herd" !in brain.species.tags || !brain.animal.profile.allows("herd")) return
        val at = brain.body.location
        val width = brain.settings().herdRadius.coerceAtLeast(1.0)
        val key = Cell(at.world.uid, brain.species.id.value, floor(at.x / width).toInt(), floor(at.z / width).toInt())
        if (positions[brain] == key) return
        remove(brain)
        positions[brain] = key
        cells.compute(key) { _, group -> (group ?: ConcurrentHashMap.newKeySet<Brain>()).also { it.add(brain) } }
    }

    fun remove(brain: Brain) {
        val key = positions.remove(brain) ?: return
        cells.computeIfPresent(key) { _, group -> group.also { it.remove(brain) }.takeIf { it.isNotEmpty() } }
        val flock = brain.flock ?: return
        flock.members.forEach {
            if (it.body.local() && it.flock === flock) {
                it.leader = null
                it.flock = null
            }
        }
    }

    private fun cached(brain: Brain) = brain.flock?.takeIf { clock.tick - it.tick < brain.settings().period }

    fun update(
        brain: Brain,
        herd: Herd,
        events: MutableList<BehaviorEvent>,
    ) {
        val flock = cached(brain) ?: connect(brain, herd)
        val sight =
            events.firstOrNull {
                it.name == "sense" && it.args["tag"].toString().removePrefix(
                    "#",
                ) == "predator"
            }
        val danger =
            when {
                events.any { it.name == "damaged" } -> {
                    brain.attacker
                }

                sight != null -> {
                    targeters.find(brain, "nearest", sight.args, clock.tick).firstOrNull()?.entity?.let {
                        Memory(it, clock.tick + brain.settings().threatMemory)
                    }
                }

                else -> {
                    null
                }
            } ?: return
        brain.threat = danger
        events += alarm(brain, herd).copy(name = "danger")
        if (flock == null || flock.warnedAt == clock.tick) return
        flock.warnedAt = clock.tick
        flock.members.filter { it !== brain }.forEach { member ->
            scheduler.runOnEntityLater(member.body, 1) {
                if (brainOf(member.body) === member && member.awake && member.animal.profile.allows("herd")) {
                    member.threat = danger
                    member.inbox += alarm(member, herd)
                }
            }
        }
    }

    private fun alarm(
        brain: Brain,
        herd: Herd,
    ) = BehaviorEvent(
        "signal",
        mapOf("name" to "danger", "defend" to herd.defends(brain.animal, brain.settings().defendBravery)),
    )

    private fun connect(
        start: Brain,
        herd: Herd,
    ): Flock? {
        val paths = targeters.paths
        if (paths != null && !paths.flocks.take(paths.tick, start.animal.id)) return null
        val members = collect(start)
        val flock = Flock(clock.tick, members)
        val candidates = members.map(current).filter { it.stage != null || start.species.stages.isEmpty() }
        val leader =
            herd.leader(candidates)?.let { elected ->
                members.firstOrNull { it.animal.id == elected.id }?.body
            }
        members.forEach {
            it.flock = flock
            if (it.leader != leader) {
                it.leader = leader
                it.inbox += BehaviorEvent("herd_leader_changed")
            }
        }
        return flock
    }

    private fun collect(start: Brain): Set<Brain> {
        val members = mutableSetOf(start)
        val queue = ArrayDeque(listOf(start))
        val radius = start.settings().herdRadius.coerceAtMost(start.settings().maxRadius)
        var remaining = MAX_SCANS
        while (queue.isNotEmpty() && members.size < MAX_FLOCK_SIZE && remaining > 0) {
            val next = queue.removeFirst()
            val here = next.body.location
            for (other in neighbors(next).take(remaining)) {
                remaining--
                if (other !in members && nearby(other, here, radius)) {
                    members.add(other)
                    queue.add(other)
                    if (members.size == MAX_FLOCK_SIZE) break
                }
            }
        }
        return members
    }

    private fun nearby(
        other: Brain,
        here: Location,
        radius: Double,
    ): Boolean {
        if (!other.body.local() || cached(other) != null) return false
        val at = other.body.location
        return at.world == here.world && at.distanceSquared(here) <= radius * radius
    }

    private fun neighbors(brain: Brain): Sequence<Brain> =
        sequence {
            val key = positions[brain] ?: return@sequence
            for (x in key.x - 1..key.x + 1) {
                for (z in key.z - 1..key.z + 1) {
                    cells[key.copy(x = x, z = z)]?.let { yieldAll(it) }
                }
            }
        }
}
