package dev.roxandi.manimals.core.behavior

import com.destroystokyo.paper.entity.ai.Goal
import com.destroystokyo.paper.entity.ai.GoalKey
import com.destroystokyo.paper.entity.ai.GoalType
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PathResult
import dev.roxandi.manimals.core.animal.isCarrier
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.time.Phase
import dev.roxandi.manimals.core.time.measure
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.entity.TextDisplay
import org.bukkit.plugin.Plugin
import org.bukkit.util.Vector
import java.util.EnumSet
import kotlin.math.atan2

/**
 * Everything the behaviors do to the world. Every method is called on the thread of the entity or the region it
 * touches.
 */
@Suppress("TooManyFunctions")
public interface BehaviorEffects {
    /** Plays a sound of the game or of a resource pack. */
    public fun sound(
        at: Location,
        sound: String,
        volume: Float,
        pitch: Float,
    )

    /** Shows particles of a name such as `heart`; false when there is no such particle or it needs more data. */
    public fun particles(
        at: Location,
        particle: String,
        count: Int,
    ): Boolean

    /** Shows [text] above [entity] for [ticks]. */
    public fun emote(
        entity: Entity,
        text: String,
        ticks: Long,
    )

    /** Sends a MiniMessage text to the chat of [player]. */
    public fun message(
        player: Player,
        text: String,
    )

    /** Shows a MiniMessage text above the hotbar of [player]. */
    public fun actionbar(
        player: Player,
        text: String,
    )

    /** Runs a command as the console. */
    public fun command(line: String)

    /** Deferred implementations check [valid] on the global thread immediately before dispatch. */
    public fun command(
        line: String,
        valid: () -> Boolean,
    ) {
        if (valid()) command(line)
    }

    /** Walks [mob] towards [to]; [speed] multiplies its own speed. Called again and again while it walks. */
    public fun walk(
        mob: Mob,
        to: Location,
        speed: Double,
    )

    /** Stops what [walk] started. */
    public fun halt(mob: Mob)

    /** Turns [mob] to [at]. */
    public fun look(
        mob: Mob,
        at: Location,
    )

    /** Sets the velocity of [entity]. */
    public fun push(
        entity: Entity,
        velocity: Vector,
    )

    /** Calls [tick] as an AI goal of [mob] while [active]; the result takes the goal away. */
    public fun drive(
        mob: Mob,
        active: () -> Boolean,
        tick: () -> Unit,
    ): () -> Unit
}

private const val HALF_TURN = 180.0

/** Recheck the order after provider calls, including a replacement navigator. */
internal fun BehaviorEffects.walk(
    brain: Brain,
    to: Location,
    speed: Double,
    travel: Travel,
    valid: () -> Boolean,
): PathResult? {
    val paths = (this as? PaperEffects)?.paths
    val mob = brain.body
    return when {
        !speed.isFinite() || speed <= 0 || !mob.canTarget(to) -> {
            PathResult.NoPath
        }

        paths == null -> {
            if (!valid()) return PathResult.NoPath
            walk(mob, to, speed)
            null
        }

        brain.carrier -> {
            paths.timings.measure(Phase.MOVEMENT) {
                paths.steer(mob, to, brain.settings().carrierSpeed * speed, travel, brain, valid)
            }
        }

        else -> {
            paths.timings.measure(Phase.MOVEMENT) { paths.native(brain, to, speed, travel, valid) }
        }
    }
}

/** [BehaviorEffects] of a Paper server. [text] turns a config text into the language of a player: a key of `lang/`. */
@Suppress("TooManyFunctions")
public class PaperEffects(
    private val plugin: Plugin,
    private val scheduler: AnimalScheduler,
    private val settings: () -> BehaviorSettings = { BehaviorSettings() },
    private val localize: (String, Player?) -> String = { value, _ -> value },
) : BehaviorEffects {
    internal var paths: CarrierPaths? = null

    public override fun sound(
        at: Location,
        sound: String,
        volume: Float,
        pitch: Float,
    ) {
        at.world.playSound(at, sound, volume, pitch)
    }

    public override fun particles(
        at: Location,
        particle: String,
        count: Int,
    ): Boolean {
        val type =
            Particle.entries.firstOrNull { it.name.equals(particle.removePrefix("minecraft:"), ignoreCase = true) }
        if (type == null || type.dataType != Void::class.java) return false
        at.world.spawnParticle(type, at, count, SPREAD, SPREAD, SPREAD)
        return true
    }

    public override fun emote(
        entity: Entity,
        text: String,
        ticks: Long,
    ) {
        val display =
            entity.world.spawn(entity.location, TextDisplay::class.java) {
                it.text(MiniMessage.miniMessage().deserialize(localize(text, null)))
                it.billboard = Display.Billboard.CENTER
                it.isPersistent = false
            }
        entity.addPassenger(display)
        scheduler.runOnEntityLater(display, ticks) { display.remove() }
    }

    public override fun message(
        player: Player,
        text: String,
    ) {
        player.sendMessage(MiniMessage.miniMessage().deserialize(localize(text, player)))
    }

    public override fun actionbar(
        player: Player,
        text: String,
    ) {
        player.sendActionBar(MiniMessage.miniMessage().deserialize(localize(text, player)))
    }

    public override fun command(line: String) = command(line) { true }

    public override fun command(
        line: String,
        valid: () -> Boolean,
    ) {
        scheduler.runGlobal {
            if (valid()) plugin.server.dispatchCommand(plugin.server.consoleSender, line.removePrefix("/"))
        }
    }

    public override fun walk(
        mob: Mob,
        to: Location,
        speed: Double,
    ) {
        if (!mob.canTarget(to)) return halt(mob)
        if (!mob.isCarrier) {
            mob.pathfinder.moveTo(to, speed)
            return
        }
        paths?.steer(mob, to, settings().carrierSpeed * speed)
    }

    public override fun halt(mob: Mob) {
        if (mob.isCarrier) {
            paths?.forget(mob)
            if (mob.passengers.none { it is Player }) {
                mob.velocity = Vector()
                mob.setGravity(true)
            }
        } else {
            mob.pathfinder.stopPathfinding()
        }
    }

    public override fun look(
        mob: Mob,
        at: Location,
    ) {
        if (!mob.canTarget(at)) return
        if (mob.isCarrier) {
            val way = at.toVector().subtract(mob.location.toVector())
            mob.setRotation(yaw(way), 0f)
        } else {
            mob.lookAt(at)
        }
    }

    public override fun push(
        entity: Entity,
        velocity: Vector,
    ) {
        entity.velocity = velocity
    }

    public override fun drive(
        mob: Mob,
        active: () -> Boolean,
        tick: () -> Unit,
    ): () -> Unit {
        val goal = BehaviorGoal(active, tick)
        plugin.server.mobGoals.addGoal(mob, 0, goal)
        return {
            if (mob.isValid && active()) halt(mob)
            plugin.server.mobGoals.removeGoal(mob, goal)
        }
    }

    private fun yaw(way: Vector): Float = (atan2(-way.x, way.z) * HALF_TURN / Math.PI).toFloat()

    private companion object {
        private const val SPREAD = 0.4
    }
}

private class BehaviorGoal(
    private val active: () -> Boolean,
    private val onTick: () -> Unit,
) : Goal<Mob> {
    override fun shouldActivate(): Boolean = active()

    override fun tick() = onTick()

    override fun getKey(): GoalKey<Mob> = KEY

    override fun getTypes(): EnumSet<GoalType> = EnumSet.of(GoalType.MOVE, GoalType.LOOK)

    private companion object {
        private val KEY = GoalKey.of(Mob::class.java, NamespacedKey(NamespacedId.DEFAULT_NAMESPACE, "behavior"))
    }
}
