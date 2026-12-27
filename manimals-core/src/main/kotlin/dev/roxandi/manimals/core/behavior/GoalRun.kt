package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.AnimalPathEvent
import dev.roxandi.manimals.api.BehaviorStatus
import dev.roxandi.manimals.api.DamagePolicy
import dev.roxandi.manimals.api.PathResult
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.StationUse
import dev.roxandi.manimals.core.scheduler.nearby
import dev.roxandi.manimals.core.scheduler.ownsSightLine
import dev.roxandi.manimals.core.scheduler.regionized
import dev.roxandi.manimals.core.stations.Station
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.behavior.Call
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.block.Container
import org.bukkit.block.data.Levelled
import org.bukkit.entity.Item
import org.bukkit.entity.Mob
import kotlin.math.cos
import kotlin.math.sin

private const val ARRIVED = 1.5

// How far an animal looks for dropped food when the behavior does not say.
private const val EAT_RADIUS = 8.0

// How far an animal looks for a station when the goal does not say (R-STN-01).
private const val STATION_RADIUS = 16.0

// A walk that takes longer than this, in goal ticks, is given up: the place cannot be reached.
private const val PATIENCE = 100

internal fun Call.targetsOwner(): Boolean = (args["target"] as? String)?.removePrefix("@") == "owner"

/**
 * One run of a goal (`goal: flee{speed=1.6}` or a movement mechanic). [tick] is called on the thread of the animal
 * while the goal is wanted, and not any more once it answered [BehaviorStatus.DONE] or [BehaviorStatus.FAILED].
 */
@Suppress("TooManyFunctions", "ReturnCount")
internal class GoalRun(
    val call: Call,
    private val brain: Brain,
    private val targeters: Targeters,
    private val effects: BehaviorEffects,
    private val now: () -> Long,
    /** The place given by a mechanic with a targeter, in place of the `target` of the goal. */
    private val fixed: Target? = null,
) {
    var status: BehaviorStatus = BehaviorStatus.RUNNING
        private set

    private var point: Location? = null
    private var escapeY: Double? = null
    private var biteAt: Long? = null
    private var ticks = 0

    // A block is eaten once per visit, not once per tick of the state.
    private var eaten = false

    // The station the animal is on its way to; it walks to it once, like `move_to` walks to its place.
    private var stationPoint: Station? = null

    private val speed = number("speed", 1.0)
    private val targetsOwner = fixed?.owner != null || (fixed == null && call.targetsOwner())
    private val homeCommand =
        fixed == null && brain.animal.profile.id != "legacy" &&
            (call.args["target"] as? String)?.removePrefix("@") == "home"
    private val targetsHome = fixed?.home != null || homeCommand
    private val roost = fixed?.roost == true || (call.args["target"] as? String)?.removePrefix("@") == "roost"
    private val travel = Travel()
    private var outcome: PathResult? = null
    private val expectedOwner = fixed?.owner ?: brain.world?.owner
    private var ownerEntityId: Int? = null
    private var ownerAt: Location? = null
    var interrupted = false
        private set

    // Reload replaces the compiled call object even when the owner order has already ended.
    fun matches(next: Call?): Boolean =
        call === next || (targetsOwner && status != BehaviorStatus.RUNNING && next?.targetsOwner() == true)

    fun cancelOwnerFollow(): Boolean {
        if (!targetsOwner || status != BehaviorStatus.RUNNING) return false
        interrupted = true
        status = BehaviorStatus.FAILED
        travel.reset()
        return true
    }

    private fun number(
        key: String,
        otherwise: Double,
    ): Double = (call.args[key] as? Number)?.toDouble() ?: otherwise

    /** The status after this tick. */
    fun tick(): BehaviorStatus {
        if (status != BehaviorStatus.RUNNING) return status
        val result =
            when (call.name) {
                "wander" -> wander()
                "graze" -> graze()
                "eat" -> eat()
                "use_station" -> station(null)
                "flee" -> flee()
                "follow" -> follow()
                "hunt" -> hunt()
                "move_to" -> moveTo()
                "look_at" -> lookAt()
                else -> stop()
            }
        finish(result)
        return status
    }

    private fun finish(result: BehaviorStatus) {
        if (status != BehaviorStatus.RUNNING) return
        status = if (outcome == PathResult.NoPath) BehaviorStatus.FAILED else result
        if (status != BehaviorStatus.RUNNING) {
            if (homeCommand) brain.homeOrder = null
            travel.reset()
            effects.halt(brain.body)
        }
    }

    // `r` belongs to the goal, not to its targeter; [reach] widens the search of a goal that needs it.
    private fun target(
        otherwise: String,
        reach: Double = 0.0,
    ): Target? {
        if (targetsOwner) return ownerTarget()
        if (targetsHome) {
            val home = targeters.find(brain, "home", emptyMap(), now()).firstOrNull() ?: return null
            return home.takeIf { if (fixed != null) fixed.home == home.home else brain.homeOrder != null }
        }
        // A target of a mechanic is followed where it goes.
        if (fixed != null) {
            val entity = fixed.entity ?: return fixed
            return entity.takeIf { it.local() && it.isValid }?.let(::Target)
        }
        val name = (call.args["target"] as? String ?: otherwise).removePrefix("@")
        val args = if (name == "prey") call.args else call.args - "r"
        val found = targeters.find(brain, name, args, now())
        if (found.isNotEmpty() || reach <= 0) return found.firstOrNull()
        return targeters.find(brain, name, args + ("r" to reach), now()).firstOrNull()
    }

    private fun ownerTarget(): Target? {
        val owner = targeters.find(brain, "owner", emptyMap(), now()).firstOrNull()
        val id = owner?.entity?.entityId
        val sameSession = ownerEntityId == null || ownerEntityId == id
        if (id != null && owner.owner == expectedOwner && sameSession) {
            ownerEntityId = id
            ownerAt = owner.at
            return owner
        }
        brain.inbox += BehaviorEvent("owner_unreachable")
        return null
    }

    private fun distance(to: Location): Double {
        val here = brain.body.location
        return if (here.world == to.world) here.distance(to) else Double.MAX_VALUE
    }

    // A region listener may replace the assignment or revoke the order during the movement check.
    private fun homeCurrent(to: Location): Boolean =
        (!homeCommand || brain.homeOrder?.invoke() == true) && target("home")?.at == to

    private fun report(
        result: PathResult?,
        to: Location?,
    ) {
        if (outcome == result || status != BehaviorStatus.RUNNING) return
        outcome = result
        if (result == null) return
        if (result == PathResult.NoPath) {
            brain.inbox += BehaviorEvent("no_path")
            if (targetsOwner) brain.inbox += BehaviorEvent("owner_unreachable")
        }
        AnimalPathEvent(brain.animal.id, brain.body.uniqueId, result, to?.cell()).callEvent()
    }

    private fun mayWalk(to: Location): Boolean = brain.body.canTarget(to) && targeters.permitted(brain, to)

    private fun ownerCurrent(): Boolean {
        val owner = targeters.find(brain, "owner", emptyMap(), now()).firstOrNull() ?: return false
        return owner.owner == expectedOwner && owner.entity?.entityId == ownerEntityId && owner.at == ownerAt
    }

    private fun current(
        to: Location,
        revision: Long,
    ): Boolean {
        if (status != BehaviorStatus.RUNNING || !mayWalk(to)) return false
        if (targetsOwner && !ownerCurrent()) return false
        if (roost && landing() != to) return false
        if (targetsHome && !homeCurrent(to)) return false
        return status == BehaviorStatus.RUNNING && brain.awake && brain.revision == revision &&
            brain.movement?.run === this && brain.policyCurrent() && brain.body.canTarget(to)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun walk(to: Location): Boolean {
        val revision = brain.revision
        val result =
            try {
                if (mayWalk(to)) {
                    effects.walk(brain, to, speed, travel) { current(to, revision) }
                } else {
                    PathResult.NoPath
                }
            } catch (failure: RuntimeException) {
                brain.warn("navigation failed: $failure")
                PathResult.NoPath
            }
        if (result != null && result != PathResult.NoPath) effects.halt(brain.body)
        report(result, to)
        return result != PathResult.NoPath && status == BehaviorStatus.RUNNING
    }

    private fun wander(): BehaviorStatus {
        val current = point
        if (current == null || distance(current) <= ARRIVED) {
            point = somewhere(number("r", brain.settings().wanderRadius))
            ticks = 0
        }
        if (++ticks > PATIENCE) return noPath(point)
        walk(checkNotNull(point))
        return BehaviorStatus.RUNNING
    }

    private fun somewhere(radius: Double): Location {
        val angle = brain.random.nextDouble() * 2 * Math.PI
        val away = radius * (HALF + brain.random.nextDouble() / 2)
        return brain.body.location.add(cos(angle) * away, 0.0, sin(angle) * away)
    }

    // Walks to the ground it eats and stays there; the grass is gone after the first mouthful.
    private fun graze(): BehaviorStatus {
        val types = (call.args["blocks"] as? List<*>)?.filterIsInstance<String>().orEmpty()
        val place = point ?: targeters.block(brain, types, call.args["r"] as? Number, 1) ?: return BehaviorStatus.FAILED
        if (regionized && !brain.body.server.isOwnedByCurrentRegion(place)) return BehaviorStatus.FAILED
        point = place
        if (distance(place) > ARRIVED) {
            if (++ticks > PATIENCE) return BehaviorStatus.FAILED
            walk(place)
        } else {
            effects.halt(brain.body)
            effects.look(brain.body, place.clone().subtract(0.0, 1.0, 0.0))
            if (!eaten && !eatGrass(place, types)) return BehaviorStatus.FAILED
        }
        return BehaviorStatus.RUNNING
    }

    // R-PRD-01: the grass turns into the ground under it and feeds the animal once per visit.
    private fun eatGrass(
        place: Location,
        types: List<String>,
    ): Boolean {
        if (!place.isChunkLoaded) return false
        val block = place.block.getRelative(BlockFace.DOWN)
        if (!brain.edits(block.location)) return true
        if (!brain.feedingEnabled) return false
        val type = block.type.key.toString()
        if (type !in types && block.type.key.key !in types) return false
        val asked = call.args["to"] as? String
        val to =
            if (asked == null) {
                Material.DIRT
            } else {
                Material.matchMaterial(asked).also { if (it == null) brain.warn("there is no block $asked to leave") }
            }
        if (to != null && block.type != to) block.type = to
        brain.grass(type)?.let { brain.feed(it) }
        eaten = true
        return true
    }

    // Walks to dropped food of the diet and eats one item (R-PRD-01); without one, to a feeder (R-STN-02).
    private fun eat(): BehaviorStatus {
        val radius = number("r", EAT_RADIUS).coerceAtMost(brain.settings().maxRadius)
        val found =
            brain.body
                .nearby(radius)
                .filterIsInstance<Item>()
                .filter { it.local() }
                .mapNotNull { item -> brain.food(item.itemStack)?.let { item to it } }
                .minByOrNull { it.first.location.distanceSquared(brain.body.location) }
                ?: return station(StationUse.FEED)
        val (item, food) = found
        if (distance(item.location) > ARRIVED) {
            biteAt = null
            if (++ticks > PATIENCE) return BehaviorStatus.FAILED
            walk(item.location)
            return BehaviorStatus.RUNNING
        }
        if (!contact()) return BehaviorStatus.RUNNING
        if (!brain.edits(item.location)) return BehaviorStatus.DONE
        if (!brain.feed(food)) return BehaviorStatus.FAILED
        val left = item.itemStack
        left.amount -= 1
        if (left.amount <= 0) item.remove() else item.itemStack = left
        return BehaviorStatus.DONE
    }

    // R-STN-02, R-STN-03: walks to a station of [use] or to the `type` of the goal, then eats, drinks or rests there.
    private fun station(use: StationUse?): BehaviorStatus {
        val found =
            stationPoint
                ?: targeters.station(brain, call.args["type"] as? String, use, call.args["r"] as? Number)?.station
                ?: return BehaviorStatus.FAILED
        stationPoint = found
        val place = found.at
        if (regionized && !brain.body.server.isOwnedByCurrentRegion(place)) return BehaviorStatus.FAILED
        if (distance(place) > ARRIVED) {
            if (++ticks > PATIENCE) return BehaviorStatus.FAILED
            walk(place)
            return BehaviorStatus.RUNNING
        }
        effects.halt(brain.body)
        effects.look(brain.body, place)
        if (!brain.edits(place)) return BehaviorStatus.DONE
        if (found.use in listOf(StationUse.FEED, StationUse.DRINK) &&
            !brain.feedingEnabled
        ) {
            return BehaviorStatus.FAILED
        }
        return when (found.use) {
            StationUse.FEED -> feedFrom(found)
            StationUse.DRINK -> drinkFrom(found)
            else -> BehaviorStatus.DONE
        }
    }

    // One item of the ration leaves the inventory of the feeder (R-STN-02).
    private fun feedFrom(station: Station): BehaviorStatus {
        val inventory = (station.at.block.state as? Container)?.inventory ?: return BehaviorStatus.FAILED
        val slot =
            (0 until inventory.size).firstOrNull { index ->
                val stack = inventory.getItem(index)
                stack != null && brain.food(stack) != null
            } ?: return BehaviorStatus.FAILED
        val stack = checkNotNull(inventory.getItem(slot))
        val food = checkNotNull(brain.food(stack))
        if (stack.amount <= 1) {
            inventory.setItem(slot, null)
        } else {
            val left = stack.clone()
            left.amount -= 1
            inventory.setItem(slot, left)
        }
        return if (brain.feed(food)) BehaviorStatus.DONE else BehaviorStatus.FAILED
    }

    // A drink takes one level of a full cauldron (R-STN-02).
    private fun drinkFrom(station: Station): BehaviorStatus {
        val block = station.at.block
        if (block.type != Material.WATER_CAULDRON) return BehaviorStatus.FAILED
        val data = block.blockData as? Levelled ?: return BehaviorStatus.FAILED
        val level = data.level
        if (level <= 0) return BehaviorStatus.FAILED
        if (!brain.drink(targeters.waterQuality)) return BehaviorStatus.FAILED
        if (level == 1) {
            block.type = Material.CAULDRON
            station.index.cauldronChanged(block, block.type)
        } else {
            data.level = level - 1
            block.blockData = data
        }
        return BehaviorStatus.DONE
    }

    // Away from the threat until far enough; with nobody to run from, to some other place.
    private fun contact(): Boolean {
        val clip = call.args["bite"] as? String ?: return true
        val tick = now()
        if (biteAt == null) {
            effects.halt(brain.body)
            brain.playOnce(tick, clip)
            val delay = brain.profile?.contact(clip) ?: number("contact", 0.0).toInt()
            biteAt = tick + delay
        }
        return tick >= checkNotNull(biteAt)
    }

    private fun flee(): BehaviorStatus {
        val reach = number("r", brain.settings().fleeRadius)
        val altitude = escapeY ?: (brain.body.location.y + number("height", 0.0)).also { escapeY = it }
        val threat = target("threat", reach)
        if (targetsOwner && threat == null) return BehaviorStatus.FAILED
        if (threat != null && threat.at.world == brain.body.world) {
            if (distance(threat.at) >= reach) return BehaviorStatus.DONE
            val away =
                brain.body.location
                    .toVector()
                    .subtract(threat.at.toVector())
                    .setY(0)
            if (away.lengthSquared() == 0.0) away.setX(1)
            val destination = brain.body.location.add(away.normalize().multiply(reach / 2))
            if ("height" in call.args) destination.y = altitude
            walk(destination)
            return BehaviorStatus.RUNNING
        }
        val place = point ?: somewhere(reach).also { it.y = altitude }
        point = place
        if (distance(place) <= ARRIVED) {
            report(PathResult.Reached, place)
            return BehaviorStatus.DONE
        }
        if (++ticks > PATIENCE) return noPath(place)
        walk(place)
        return BehaviorStatus.RUNNING
    }

    private fun hunt(): BehaviorStatus {
        if (brain.animal.profile.damage == DamagePolicy.SAFE ||
            !brain.permits(ProfileAction.HARM, brain.body.location)
        ) {
            return BehaviorStatus.FAILED
        }
        val name = if (call.args["target"] == "threat") "threat" else "prey"
        val prey = targeters.find(brain, name, call.args, now()).firstOrNull() ?: return BehaviorStatus.FAILED
        val body = brain.body
        if (prey.at.world != body.world ||
            distance(prey.at) > number("r", brain.settings().herdRadius)
        ) {
            return BehaviorStatus.FAILED
        }
        val victim = prey.entity as? Mob ?: return BehaviorStatus.FAILED
        if (!body.ownsSightLine(victim)) return BehaviorStatus.FAILED
        if (distance(prey.at) > ARRIVED || !body.hasLineOfSight(victim)) {
            walk(prey.at)
            return BehaviorStatus.RUNNING
        }
        if (!brain.permits(ProfileAction.HARM, victim.location)) return BehaviorStatus.FAILED
        body.attack(victim)
        return BehaviorStatus.DONE
    }

    private fun follow(): BehaviorStatus {
        if (targetsOwner && !brain.animal.profile.allows("pet")) return followFailed()
        val target = target("herd") ?: return BehaviorStatus.FAILED
        if (!brain.body.canTarget(target.at)) return followFailed()
        val distance = distance(target.at)
        if (distance > number("distance", brain.settings().followDistance)) {
            if (targetsOwner && stalled(target.at, distance)) return noPath(target.at)
            walk(target.at)
            if (targetsOwner && outcome != PathResult.Deferred) ticks++
        } else {
            point = null
            ticks = 0
            travel.reset()
            effects.halt(brain.body)
            report(PathResult.Reached, target.at)
        }
        return BehaviorStatus.RUNNING
    }

    private fun followFailed(): BehaviorStatus {
        if (targetsOwner) brain.inbox += BehaviorEvent("owner_unreachable")
        return BehaviorStatus.FAILED
    }

    // Measure the body's progress towards the current target, so owner movement alone cannot reset the limit.
    private fun stalled(
        target: Location,
        distance: Double,
    ): Boolean {
        val previous = point
        if (previous == null || previous.world != target.world || previous.distance(target) - distance >= HALF) {
            point = brain.body.location
            ticks = 0
        }
        return ticks >= PATIENCE
    }

    private fun moveTo(): BehaviorStatus {
        if (roost) return land()
        // The place is taken once: an animal sent to a block goes to that block.
        val place = point ?: target("self")?.takeIf { it.entity != brain.body }?.at ?: return BehaviorStatus.FAILED
        if (!brain.body.canTarget(place)) return noPath(place)
        if (targetsHome) return goHome(place)
        if (!targetsOwner) point = place
        if (distance(place) <= number("distance", ARRIVED)) {
            report(PathResult.Reached, place)
            return BehaviorStatus.DONE
        }
        if (++ticks > PATIENCE) return noPath(place)
        walk(place)
        return BehaviorStatus.RUNNING
    }

    private fun goHome(place: Location): BehaviorStatus {
        val destination = place.cell()
        if (brain.body.location.cell() == destination) {
            if (!current(place, brain.revision) || !brain.body.isValid || brain.body.location.cell() != destination) {
                return BehaviorStatus.FAILED
            }
            report(PathResult.Reached, place)
            return BehaviorStatus.DONE
        }
        if (++ticks > PATIENCE) return noPath(place)
        return if (walk(place)) BehaviorStatus.RUNNING else BehaviorStatus.FAILED
    }

    private fun noPath(place: Location?): BehaviorStatus {
        report(PathResult.NoPath, place)
        return BehaviorStatus.FAILED
    }

    private fun landing(): Location? = targeters.roost(brain, fixed?.anchor ?: call.args["name"] as? String)?.at

    private fun land(): BehaviorStatus {
        val place = landing() ?: return noPath(null)
        if (distance(place) <= LANDING_DISTANCE) {
            report(PathResult.Reached, place)
            return BehaviorStatus.DONE
        }
        if (++ticks > PATIENCE) return noPath(place)
        return if (walk(place)) BehaviorStatus.RUNNING else BehaviorStatus.FAILED
    }

    private fun lookAt(): BehaviorStatus {
        val target = target("players") ?: return BehaviorStatus.FAILED
        effects.look(brain.body, target.at)
        return BehaviorStatus.RUNNING
    }

    private fun stop(): BehaviorStatus {
        effects.halt(brain.body)
        return BehaviorStatus.RUNNING
    }

    private companion object {
        private const val HALF = 0.5
        private const val LANDING_DISTANCE = 0.15
    }
}
