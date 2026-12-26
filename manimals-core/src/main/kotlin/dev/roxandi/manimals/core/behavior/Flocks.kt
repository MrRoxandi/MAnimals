package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.Herd
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.scheduler.nearby
import dev.roxandi.manimals.core.scheduler.regionized
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.time.GameClock
import org.bukkit.entity.Entity

internal fun Entity.local(): Boolean = if (regionized) server.isOwnedByCurrentRegion(this) else server.isPrimaryThread

internal class Flock(
    val tick: Long,
    val members: Set<Brain>,
) {
    var warned = false
}

internal class Flocks(
    private val brainOf: (Entity) -> Brain?,
    private val targeters: Targeters,
    private val scheduler: AnimalScheduler,
    private val clock: GameClock,
    private val current: (Brain) -> Animal,
) {
    fun update(
        brain: Brain,
        herd: Herd,
        events: MutableList<BehaviorEvent>,
    ) {
        val flock = brain.flock?.takeIf { it.tick == clock.tick } ?: connect(brain, herd)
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
        if (flock.warned) return
        flock.warned = true
        flock.members.filter { it !== brain }.forEach { member ->
            scheduler.runOnEntityLater(member.body, 1) {
                if (brainOf(member.body) === member && member.awake) {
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
    ): Flock {
        val members = mutableSetOf(start)
        val queue = ArrayDeque(listOf(start))
        val radius = start.settings().herdRadius.coerceAtMost(start.settings().maxRadius)
        while (queue.isNotEmpty()) {
            val body = queue.removeFirst().body
            val here = body.location
            body
                .nearby(radius)
                .filter { it.local() }
                .mapNotNull(brainOf)
                .filter {
                    it.awake && it.animal.profile.allows("herd") && it.species.id == start.species.id &&
                        it.body.location.distanceSquared(here) <= radius * radius
                }.filterTo(queue) { members.add(it) }
        }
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
}
