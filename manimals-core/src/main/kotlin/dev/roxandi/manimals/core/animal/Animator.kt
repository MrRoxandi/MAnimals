package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelClip
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.engine.model.AnimationCommand
import dev.roxandi.manimals.engine.model.AnimationPlayer
import dev.roxandi.manimals.engine.model.AnimationSettings
import dev.roxandi.manimals.engine.model.Pose
import org.bukkit.Color
import org.bukkit.entity.Entity
import kotlin.math.abs
import kotlin.math.hypot

// How much the scale of a model has to change before the backend is told, R-LIFE-02.
private const val SCALE_STEP = 0.005

/**
 * Tells the model of one body what to play: the movement is measured from where the body was at the last tick, and
 * the backend hears of it only when the animation changes.
 */
internal class Animator(
    private val models: ModelBackend,
    internal val tracker: ModelTracker,
    /** The model that is drawn. */
    internal val model: NamespacedId,
    private val body: Entity,
    movement: MovementClass,
    private val player: AnimationPlayer,
    private val settings: () -> AnimationSettings,
    private var seenAt: Long,
    scale: Double,
    private val pinned: Boolean = false,
    val lengths: Map<String, Long> = emptyMap(),
) {
    fun channel(
        layer: String,
        clip: ModelClip?,
    ) = models.channel(tracker, layer, clip)

    fun state(default: String): String {
        val name = riding ?: default
        return equipment.asReversed().firstNotNullOfOrNull { it.animations[name] } ?: name
    }

    /** What the behavior says about the animation; empty without one, then the movement alone picks it. */
    @Volatile
    var pose: Pose = Pose()

    var equipment: List<dev.roxandi.manimals.api.CosmeticEffects> = emptyList()
    private var lastState: String? = null
    private var riding: String? = null

    fun ride(
        animation: String?,
        pitch: Double,
        roll: Double,
    ) {
        riding = animation
        models.tilt(tracker, pitch, roll)
    }

    private val flies = movement == MovementClass.FLYING || movement == MovementClass.HOVER
    private var seen = body.location
    private var drawnScale = scale

    /** Call it on the thread of the entity. */
    fun tick(now: Long) {
        val elapsed = now - seenAt
        if (elapsed <= 0) return
        val here = body.location
        val moved = if (here.world == seen.world) hypot(here.x - seen.x, here.z - seen.z) / elapsed else 0.0
        seen = here
        seenAt = now
        val motion = settings().motion(moved, body.isInWater, flies && !body.isOnGround)
        val state = riding ?: pose.animation ?: motion.animation
        if (state != lastState) {
            lastState = state
            equipment.mapNotNull { it.sounds[state] }.forEach { body.world.playSound(here, it, 1f, 1f) }
        }
        val override = equipment.asReversed().firstNotNullOfOrNull { it.animations[state] }
        val effective = pose.copy(animation = override ?: riding ?: pose.animation)
        play(player.tick(now, effective, motion) ?: return)
    }

    /** Plays an animation once; nothing happens when the model lacks it. */
    fun once(
        now: Long,
        name: String,
    ) {
        play(player.once(now, name, pose.mood) ?: return)
    }

    /** The ticks a transition waits for the animation [name]. */
    fun waitFor(name: String): Long = player.wait(name, pose.mood)

    fun tint(
        bone: String,
        color: Color?,
    ) {
        models.setTint(tracker, bone, color)
    }

    fun show(
        bone: String,
        visible: Boolean,
    ) {
        models.setPartVisible(tracker, bone, visible)
    }

    /**
     * R-LIFE-02: the model grows with the animal. Only a visible change is sent, so a turn does not cost an update of
     * the model of a body that barely grew.
     */
    fun scale(value: Double) {
        if (pinned || abs(value - drawnScale) < SCALE_STEP) return
        drawnScale = value
        models.setScale(tracker, value)
    }

    private fun play(command: AnimationCommand) {
        val name = command.name
        if (name == null) {
            models.stopAnimation(tracker)
        } else {
            models.playAnimation(tracker, name, if (command.once) AnimationMode.ONCE else AnimationMode.LOOP)
        }
    }

    fun stop() {
        models.stopAnimation(tracker)
    }
}
