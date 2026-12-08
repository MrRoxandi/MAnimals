package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.providers.AnimationMode
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.engine.model.AnimationPlayer
import dev.roxandi.manimals.engine.model.AnimationSettings
import dev.roxandi.manimals.engine.model.Pose
import org.bukkit.entity.Entity
import kotlin.math.hypot

/**
 * Tells the model of one body what to play: the movement is measured from where the body was at the last tick, and
 * the backend hears of it only when the animation changes.
 */
internal class Animator(
    private val models: ModelBackend,
    private val tracker: ModelTracker,
    private val body: Entity,
    movement: MovementClass,
    private val player: AnimationPlayer,
    private val settings: () -> AnimationSettings,
    private var seenAt: Long,
) {
    private val flies = movement == MovementClass.FLYING || movement == MovementClass.HOVER
    private var seen = body.location

    /** Call it on the thread of the entity. */
    fun tick(now: Long) {
        val elapsed = now - seenAt
        if (elapsed <= 0) return
        val here = body.location
        val moved = if (here.world == seen.world) hypot(here.x - seen.x, here.z - seen.z) / elapsed else 0.0
        seen = here
        seenAt = now
        val motion = settings().motion(moved, body.isInWater, flies && !body.isOnGround)
        // Nothing drives the behavior of the animals yet, so their movement alone picks the animation.
        val command = player.tick(now, Pose(), motion) ?: return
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
