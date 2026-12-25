package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimationProfile
import dev.roxandi.manimals.api.ClipMarker
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.providers.ModelClip
import dev.roxandi.manimals.engine.model.AnimationSettings
import dev.roxandi.manimals.engine.model.Motion
import dev.roxandi.manimals.engine.model.Pose
import dev.roxandi.manimals.engine.random.SeededRandom
import org.bukkit.Particle
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import kotlin.math.hypot

private const val TPS = 20
private const val MIN_RATE = 0.25
private const val MAX_RATE = 4.0
private const val VARIANT_STREAM = 6L

internal class ProfilePlayer(
    private val body: Entity,
    private val movement: MovementClass,
    private val profile: AnimationProfile,
    private val animator: Animator?,
    private val settings: () -> AnimationSettings,
    seed: Long,
    now: Long,
    private val signal: (String) -> Unit,
) {
    private val lengths = animator?.lengths.orEmpty()
    private val sequence = ClipSequence(profile, lengths)
    private val random = SeededRandom(seed).stream(VARIANT_STREAM)
    private val layers = mutableMapOf<String, Long>()
    private var seen = body.location
    private var at = now
    private var nextIdle = Long.MAX_VALUE
    private var once = false

    @Volatile private var rate = 1f
    var pose = Pose()

    fun tick(now: Long) {
        if (now <= at) return
        val here = body.location
        val speed = hypot(here.x - seen.x, here.z - seen.z) / (now - at)
        val rise = here.y - seen.y
        seen = here
        at = now
        val flying = movement == MovementClass.FLYING || movement == MovementClass.HOVER
        val motion = settings().motion(speed, body.isInWater, flying && !body.isOnGround)
        val role = select(motion, rise)
        val cue = sequence.step(now, role, rate, ::marker)
        if (cue != null) play(cue)
        val base = profile.speeds[role]
        rate = if (once || base == null) 1f else (speed * TPS / base).coerceIn(MIN_RATE, MAX_RATE).toFloat()
        layers(role, now)
        idle(role, now)
    }

    private fun select(
        motion: Motion,
        rise: Double,
    ): String {
        val context = context(motion)
        val default = pose.animation ?: motion.animation
        val state = animator?.stateOverride(default) ?: default
        val vertical =
            when {
                rise > 0 -> "ascend"
                rise < 0 -> "descend"
                else -> null
            }
        val moving = if (motion == Motion.HOVER || motion == Motion.STAND) "idle" else "move"
        val hurt = body is LivingEntity && body.noDamageTicks > 0
        val candidates = listOfNotNull(pose.animation, vertical, state, motion.animation, moving, "idle")
        return candidates.firstNotNullOfOrNull { candidate ->
            val role = "$context.$candidate"
            val options = listOfNotNull("${role}_hurt".takeIf { hurt }, "${role}_${pose.mood}", role)
            options.firstOrNull(profile.roles::containsKey)
        } ?: state
    }

    private fun context(motion: Motion) =
        when (motion) {
            Motion.FLY, Motion.HOVER -> "air"
            Motion.SWIM -> if (body.isUnderWater) "water" else "surface"
            else -> "ground"
        }

    private fun idle(
        role: String,
        now: Long,
    ) {
        val options = pose.idleVariants.ifEmpty { profile.idleVariants }
        if (role != "ground.idle" || options.isEmpty()) {
            nextIdle = Long.MAX_VALUE
        } else if (nextIdle == Long.MAX_VALUE || now >= nextIdle) {
            if (now >= nextIdle && !once) once(now, options[random.nextInt(options.size)])
            val every = settings().idleVariantsEvery
            nextIdle = now + every.from.ticks + random.nextInt((every.to.ticks - every.from.ticks + 1).toInt())
        }
    }

    private fun layers(
        role: String,
        now: Long,
    ) {
        profile.layers.forEach { (name, layer) ->
            val enabled = layer.enabledIn.isEmpty() || (!once && role in layer.enabledIn)
            if (!enabled) {
                if (layers.remove(name) != null) animator?.channel(name, null)
            } else if (now >= (layers[name] ?: 0L)) {
                val timed = layer.interval > 0
                val clip = ModelClip(layer.clip, timed, priority = layer.priority, bones = layer.bones)
                animator?.channel(name, clip)
                layers[name] = if (timed) now + layer.interval else Long.MAX_VALUE
            }
        }
    }

    fun contact(name: String): Int? =
        profile.markers[profile.roles[name] ?: name]?.firstOrNull { it.event == "contact" }?.tick

    fun once(
        now: Long,
        name: String,
    ) {
        val clip = profile.roles[name] ?: name
        val duration =
            lengths[clip] ?: profile.markers[clip]
                ?.lastOrNull()
                ?.tick
                ?.toLong() ?: return
        play(sequence.once(now, clip, duration.coerceAtMost(settings().timeout.ticks).toInt(), ::marker))
    }

    private fun play(cue: Cue) {
        once = cue.once
        animator?.channel("", ModelClip(cue.clip, cue.once, cue.blend, speed = { rate }))
    }

    private fun marker(marker: ClipMarker) {
        signal(marker.event)
        marker.sound?.let { body.world.playSound(body.location, it, 1f, 1f) }
        marker.particle?.let { body.world.spawnParticle(Particle.valueOf(it), body.location, 1) }
    }
}
