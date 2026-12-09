package dev.roxandi.manimals.core.behavior

import com.destroystokyo.paper.entity.ai.Goal
import com.destroystokyo.paper.entity.ai.GoalKey
import com.destroystokyo.paper.entity.ai.GoalType
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.animal.isCarrier
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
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

// How high a body without AI hops over a block.
private const val CARRIER_HOP = 0.42
private const val HALF_TURN = 180.0

/** [BehaviorEffects] of a Paper server. [text] turns a config text into the language of a player: a key of `lang/`. */
@Suppress("TooManyFunctions")
public class PaperEffects(
    private val plugin: Plugin,
    private val scheduler: AnimalScheduler,
    private val settings: () -> BehaviorSettings = { BehaviorSettings() },
    private val localize: (String, Player?) -> String = { value, _ -> value },
) : BehaviorEffects {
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

    public override fun command(line: String) {
        scheduler.runGlobal { plugin.server.dispatchCommand(plugin.server.consoleSender, line.removePrefix("/")) }
    }

    public override fun walk(
        mob: Mob,
        to: Location,
        speed: Double,
    ) {
        if (!mob.isCarrier) {
            mob.pathfinder.moveTo(to, speed)
            return
        }
        // ponytail: straight line and a hop at walls; the navigator of the movement controllers replaces it.
        val way = to.toVector().subtract(mob.location.toVector()).setY(0)
        if (way.lengthSquared() == 0.0) return
        val step = way.normalize().multiply(settings().carrierSpeed * speed)
        val up = if (mob.isOnGround && mob.velocity.lengthSquared() < STUCK) CARRIER_HOP else mob.velocity.y
        mob.velocity = Vector(step.x, up, step.z)
        mob.setRotation(yaw(way), 0f)
    }

    public override fun halt(mob: Mob) {
        if (mob.isCarrier) {
            mob.velocity = Vector(0.0, mob.velocity.y, 0.0)
        } else {
            mob.pathfinder.stopPathfinding()
        }
    }

    public override fun look(
        mob: Mob,
        at: Location,
    ) {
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
        return { plugin.server.mobGoals.removeGoal(mob, goal) }
    }

    private fun yaw(way: Vector): Float = (atan2(-way.x, way.z) * HALF_TURN / Math.PI).toFloat()

    private companion object {
        private const val SPREAD = 0.4
        private const val STUCK = 0.01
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
