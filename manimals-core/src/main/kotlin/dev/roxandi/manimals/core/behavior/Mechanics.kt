package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.providers.CropProvider
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.behavior.Call
import dev.roxandi.manimals.engine.behavior.WordArgs
import dev.roxandi.manimals.engine.behavior.WordArgsBuilder
import dev.roxandi.manimals.engine.behavior.wordSchema
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueType
import org.bukkit.Color
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.util.Vector

private val TEXT = ValueType.TEXT
private val NUMBER = ValueType.NUMBER

// TODO(Q-104): the numbers of the mechanics when their arguments are not written.
private const val PARTICLES = 5
private const val EMOTE_TICKS = 40L
private const val LEAP_UP = 0.4

/** One use of a mechanic on one target. */
internal class MechanicUse(
    val call: Call,
    /** The animal whose behavior asks. */
    val self: Brain,
    /** Whom it is done to; for a mechanic with [Mechanic.moves] the place the animal goes or looks to. */
    val target: Target?,
    /** The behavior of [target], when it is an animal with one. */
    val brain: Brain?,
    val effects: BehaviorEffects,
    /** Makes [self] run the goal of [Call] until the activity changes. */
    val order: (Call, Target?) -> Unit,
    val now: Long,
    /** The plantings of the crop bridge (R-BRG-05); null without the bridge. */
    val crops: () -> CropProvider? = { null },
) {
    val revision = self.revision

    fun text(key: String): String? = call.args[key] as? String

    fun number(
        key: String,
        otherwise: Double,
    ): Double = (call.args[key] as? Number)?.toDouble() ?: otherwise

    /** Warns, once for each text. */
    fun warn(message: String) = self.warn(message)
}

/** A mechanic of the actions: its id, its arguments and what it does. */
internal abstract class Mechanic(
    val id: String,
    args: WordArgsBuilder.() -> Unit = {},
    /** The plugin that owns the word; without it the word is off (R-CFG-11), `null` for the words of the core. */
    val plugin: String? = null,
) {
    val args: WordArgs = wordSchema(args)

    /** The animal itself moves or looks, and the targeter says where to. */
    open val moves: Boolean = false

    abstract fun apply(use: MechanicUse)
}

internal object AnimationMechanic : Mechanic("animation", { required("name", TEXT) }) {
    override fun apply(use: MechanicUse) {
        use.brain?.playOnce(use.now, use.text("name") ?: return)
    }
}

internal object SoundMechanic : Mechanic("sound", {
    required("s", TEXT)
    optional("volume", NUMBER)
    optional("pitch", NUMBER)
}) {
    override fun apply(use: MechanicUse) {
        val sound = use.text("s") ?: return
        val at = use.target?.at ?: return
        use.effects.sound(at, sound, use.number("volume", 1.0).toFloat(), use.number("pitch", 1.0).toFloat())
    }
}

internal object ParticlesMechanic : Mechanic("particles", {
    required("p", TEXT)
    optional("count", ValueType.INT)
}) {
    override fun apply(use: MechanicUse) {
        val particle = use.text("p") ?: return
        val at = use.target?.at ?: return
        val above = at.clone().add(0.0, use.target.entity?.height ?: 0.0, 0.0)
        if (!use.effects.particles(above, particle, use.number("count", PARTICLES.toDouble()).toInt())) {
            use.warn("there is no particle $particle that needs no data")
        }
    }
}

internal object EmoteMechanic : Mechanic("emote", {
    required("icon", TEXT)
    optional("time", ValueType.DURATION)
}) {
    override fun apply(use: MechanicUse) {
        val entity = use.target?.entity ?: return
        use.effects.emote(entity, use.text("icon") ?: return, (use.call.args["time"] as? Ticks)?.ticks ?: EMOTE_TICKS)
    }
}

internal object TintMechanic : Mechanic("tint", {
    optional("color", TEXT)
    required("bone", TEXT)
}) {
    override fun apply(use: MechanicUse) {
        val bone = use.text("bone") ?: return
        // Without a colour the tint is taken off.
        val text = use.text("color")
        val color = text?.removePrefix("#")?.toIntOrNull(HEX)?.takeIf { it in 0..WHITE }
        if (text != null && color == null) {
            use.warn("a colour is written as #rrggbb, not $text")
            return
        }
        use.brain?.animator?.tint(bone, color?.let(Color::fromRGB))
    }

    private const val HEX = 16
    private const val WHITE = 0xFFFFFF
}

internal object BoneVisibleMechanic : Mechanic("bone_visible", {
    required("bone", TEXT)
    required("visible", ValueType.BOOL)
}) {
    override fun apply(use: MechanicUse) {
        val bone = use.text("bone") ?: return
        use.brain?.animator?.show(bone, use.call.args["visible"] == true)
    }
}

internal object GoalMechanic : Mechanic("goal", {
    required("name", ValueType.TEXT)
    goalArgs(variable = false)
}) {
    override fun apply(use: MechanicUse) {
        val name = use.text("name") ?: return
        if (name !in GOAL_NAMES) {
            use.warn("there is no goal $name")
            return
        }
        // The goal of another animal belongs to its own behavior; only its own can be ordered.
        if (use.brain === use.self) use.order(Call(name, use.call.args - "name", use.call.source), null)
    }
}

// The movement mechanics are the goals of the same names, until the activity changes.
internal abstract class MovementMechanic(
    id: String,
) : Mechanic(id, { goalArgs() }) {
    override val moves: Boolean = true

    override fun apply(use: MechanicUse) = use.order(use.call, use.target)
}

internal object MoveToMechanic : MovementMechanic("move_to")

internal object LookAtMechanic : MovementMechanic("look_at")

internal object FollowMechanic : MovementMechanic("follow")

internal object FleeMechanic : MovementMechanic("flee")

internal object StopMechanic : MovementMechanic("stop")

// Eats dropped food of the diet (R-PRD-01); the goal turns into a walk and a mouthful.
internal object EatMechanic : MovementMechanic("eat")

internal object JumpMechanic : Mechanic("jump", { optional("power", NUMBER) }) {
    override fun apply(use: MechanicUse) {
        val entity = use.target?.entity ?: return
        use.effects.push(entity, entity.velocity.setY(use.number("power", use.self.settings().jumpPower)))
    }
}

internal object LeapMechanic : Mechanic("leap", { optional("power", NUMBER) }) {
    override val moves: Boolean = true

    // Towards the target, or ahead without one.
    override fun apply(use: MechanicUse) {
        val body = use.self.body
        val to = use.target?.takeIf { it.entity != body && it.at.world == body.world }
        val way: Vector =
            to?.at?.toVector()?.subtract(body.location.toVector())
                ?: body.location.direction
        way.setY(0)
        if (way.lengthSquared() == 0.0) return
        use.effects.push(
            body,
            way.normalize().multiply(use.number("power", use.self.settings().leapPower)).setY(LEAP_UP),
        )
    }
}

internal object EmotionMechanic : Mechanic("emotion", {
    required("type", TEXT)
    optional("add", NUMBER)
}) {
    private val NAME = Regex("[a-z0-9_./-]+")

    override fun apply(use: MechanicUse) {
        val type = use.text("type")
        // TODO(Q-114): without `add` the emotion is not changed.
        val add = (use.call.args["add"] as? Number)?.toDouble()
        if (type != null && add != null) {
            if (NAME.matches(type)) {
                use.brain?.addEmotion(type, add, use.now)
            } else {
                use.warn("an emotion is named a-z, 0-9, _, -, . or /, not $type")
            }
        }
    }
}

internal object NeedMechanic : Mechanic("need", {
    required("type", TEXT)
    optional("add", NUMBER)
}) {
    private val NAME = Regex("[a-z0-9_./-]+")

    override fun apply(use: MechanicUse) {
        val type = use.text("type")
        val add = (use.call.args["add"] as? Number)?.toDouble()
        val receiver = use.brain ?: return
        if (type != null && add != null) {
            if (NAME.matches(type)) {
                receiver.addNeed(type, add)
            } else {
                use.warn("a need is named a-z, 0-9, _, -, . or /, not $type")
            }
        }
    }
}

// A signal to itself never gets here: the engine delivers it in the same tick.
@Suppress("ReturnCount")
internal object SignalMechanic : Mechanic("signal", { required("name", TEXT) }) {
    override fun apply(use: MechanicUse) {
        val receiver = use.brain ?: return
        val name = use.text("name") ?: return
        if (receiver === use.self) return
        // Who the sender is afraid of is a threat to those it warns.
        use.self.threat
            ?.takeIf { it.until >= use.now }
            ?.let { receiver.threat = it }
        receiver.inbox += BehaviorEvent("signal", mapOf("name" to name))
    }
}

internal object MessageMechanic : Mechanic("message", { required("text", TEXT) }) {
    override fun apply(use: MechanicUse) {
        val player = use.target?.entity as? Player ?: return
        use.effects.message(player, use.text("text") ?: return)
    }
}

internal object ActionbarMechanic : Mechanic("actionbar", { required("text", TEXT) }) {
    override fun apply(use: MechanicUse) {
        val player = use.target?.entity as? Player ?: return
        use.effects.actionbar(player, use.text("text") ?: return)
    }
}

/** R-RIDE-09: the animal throws off its riders, each time with the [chance] given (always without one). */
internal object ThrowRiderMechanic : Mechanic("throw_rider", { optional("chance", ValueType.CHANCE) }) {
    override fun apply(use: MechanicUse) {
        val chance =
            when (val given = use.call.args["chance"]) {
                is dev.roxandi.quill.core.value.Chance -> given.share
                is Number -> given.toDouble()
                else -> 1.0
            }
        if (use.self.random.nextDouble() < chance) use.self.body.eject()
    }
}

internal object CommandMechanic : Mechanic("command", { required("cmd", TEXT) }) {
    // Once for each target.
    override fun apply(use: MechanicUse) {
        if (use.target?.entity != null && use.target.entity !is LivingEntity) return
        val brain = use.self
        val revision = use.revision
        val current = brain.policyCurrent
        use.effects.command(use.text("cmd") ?: return) { brain.revision == revision && current() }
    }
}

/**
 * R-BRG-05: the animal eats the ripe planting at the target and the mouthful feeds it, as a block of `graze` does.
 * The planting is found by the targeter `@crop{r, ripe}` or by the block under the feet, and the bridge eats it.
 */
internal object EatCropMechanic : Mechanic("eat_crop", plugin = CUSTOM_CROPS) {
    override fun apply(use: MechanicUse) {
        val target = use.target?.takeIf { use.self.feedingEnabled && use.self.edits(it.at) } ?: return
        val provider = use.crops() ?: return
        val crop = provider.cropAt(target.at.block)
        if (crop != null && crop.ripe && provider.eat(crop)) {
            use.self.grass(crop.id)?.let(use.self::feed)
        }
    }
}

/** R-BRG-05: the manure of the animal makes the planting at the target grow faster. */
internal object FertilizeMechanic : Mechanic("fertilize", plugin = CUSTOM_CROPS) {
    override fun apply(use: MechanicUse) {
        val target = use.target?.takeIf { use.self.edits(it.at) } ?: return
        val provider = use.crops() ?: return
        provider.cropAt(target.at.block)?.let(provider::fertilize)
    }
}

/** R-BRG-05: the animal tills the ground at the target into the farmland of the crop plugin. */
internal object TillMechanic : Mechanic("till", plugin = CUSTOM_CROPS) {
    override fun apply(use: MechanicUse) {
        val target = use.target?.takeIf { use.self.edits(it.at) } ?: return
        use.crops()?.till(target.at.block)
    }
}

/** The mechanics that only work with the bridge of the crop plugin (R-BRG-05). */
internal val BRIDGE_MECHANICS: List<Mechanic> =
    listOf(
        EatCropMechanic,
        FertilizeMechanic,
        TillMechanic,
    )

/** The mechanics that do something to the world or to another animal. */
internal val CORE_MECHANICS: List<Mechanic> =
    listOf(
        AnimationMechanic,
        SoundMechanic,
        ParticlesMechanic,
        EmoteMechanic,
        TintMechanic,
        BoneVisibleMechanic,
        GoalMechanic,
        MoveToMechanic,
        LookAtMechanic,
        FollowMechanic,
        FleeMechanic,
        StopMechanic,
        EatMechanic,
        JumpMechanic,
        LeapMechanic,
        EmotionMechanic,
        NeedMechanic,
        SignalMechanic,
        MessageMechanic,
        ActionbarMechanic,
        CommandMechanic,
        ThrowRiderMechanic,
    )
