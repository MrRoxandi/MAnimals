package dev.roxandi.manimals.engine.model

import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.random.RandomSource

private const val IDLE = "idle"

// `idle2` to `idle9`.
private const val FIRST_VARIANT = 2
private const val LAST_VARIANT = 9

// TODO(Q-99): the chain of every species; its own `fallback` replaces single links.
private val DEFAULT_FALLBACK =
    mapOf(
        "run" to "walk",
        "walk" to IDLE,
        "glide" to "fly",
        "fly" to "fly_idle",
        "ride_gallop" to "run",
        "ride_trot" to "walk",
        "ride_walk" to "walk",
        "ride_idle" to IDLE,
    )

/** What the body does, and the standard animation that shows it when the state names none. */
enum class Motion(
    val animation: String,
) {
    STAND(IDLE),
    WALK("walk"),
    RUN("run"),
    SWIM("swim"),
    FLY("fly"),
    HOVER("fly_idle"),
}

/**
 * Finds the animations of one model. [available] are its names, [renames] map a name of the model to the standard
 * name it stands for, [fallback] a standard name to the one played when the model lacks it.
 */
class AnimationResolver(
    private val available: Set<String>,
    renames: Map<String, String> = emptyMap(),
    fallback: Map<String, String> = emptyMap(),
) {
    private val renamed =
        renames.entries.filter { it.key in available }.associate { (model, standard) -> standard to model }
    private val chain = DEFAULT_FALLBACK + fallback

    /** The animation of the model for exactly [name], the variant of [mood] first; null when it has neither. */
    fun find(
        name: String,
        mood: String? = null,
    ): String? = mood?.let { exact("${name}_$it") } ?: exact(name)

    /** [find] along the fallback chain of [name], which ends at `idle`; null when the model lacks even that. */
    fun resolve(
        name: String,
        mood: String? = null,
    ): String? {
        val names = generateSequence(name) { chain[it] }
        val seen = HashSet<String>()
        // `seen` stops a chain of the config that goes in a circle.
        return names.takeWhile(seen::add).firstNotNullOfOrNull { find(it, mood) } ?: find(IDLE, mood)
    }

    // TODO(Q-103): the names of `idle_variants` join the numbered ones.

    /** The idle variants of the model: `idle2` to `idle9` and the [named] ones, those that it has. */
    fun idleVariants(
        named: List<String>,
        mood: String? = null,
    ): List<String> =
        ((FIRST_VARIANT..LAST_VARIANT).map { "$IDLE$it" } + named).mapNotNull { find(it, mood) }.distinct()

    private fun exact(name: String): String? = renamed[name] ?: name.takeIf { it in available }
}

private const val TICKS_PER_SECOND = 20.0

// TODO(Q-100): the defaults of the `animation` section of config.yml.
private const val WALK_SPEED = 0.2
private const val RUN_SPEED = 3.0
private val VARIANTS_EVERY = ValueRange(Ticks(160), Ticks(400))
private val TIMEOUT = Ticks(60)

/** The `animation` section of `config.yml`. Speeds are in blocks per second. */
data class AnimationSettings(
    val walkSpeed: Double = WALK_SPEED,
    val runSpeed: Double = RUN_SPEED,
    val idleVariantsEvery: ValueRange<Ticks> = VARIANTS_EVERY,
    /** The longest a transition waits for an animation (`anim_timeout`). */
    val timeout: Ticks = TIMEOUT,
) {
    /**
     * What a body that covered [blocksPerTick] along the ground does. [airborne] is for bodies that fly: a jumping
     * walker keeps its gait.
     */
    fun motion(
        blocksPerTick: Double,
        inWater: Boolean,
        airborne: Boolean,
    ): Motion {
        // TODO(Q-101): nothing tells gliding from flying yet, so `glide` plays only when a state names it.
        val speed = blocksPerTick * TICKS_PER_SECOND
        return when {
            inWater -> Motion.SWIM
            airborne -> if (speed > walkSpeed) Motion.FLY else Motion.HOVER
            speed > runSpeed -> Motion.RUN
            speed > walkSpeed -> Motion.WALK
            else -> Motion.STAND
        }
    }
}

/** What the behavior of an animal says about its animation; empty without a behavior. */
data class Pose(
    /** `animation:` of the active leaf of `activity`. */
    val animation: String? = null,
    /** The name of the active state of `mood`. */
    val mood: String? = null,
    /** The `idle_variants` of the active state. */
    val idleVariants: List<String> = emptyList(),
)

/** What to tell the model; a null [name] stops the animation. */
data class AnimationCommand(
    val name: String?,
    val once: Boolean = false,
)

/**
 * Decides which animation one animal shows: a command comes out only when the model has to change. [length] is the
 * length of an animation of the model in ticks. Not thread safe, like the animal it belongs to.
 */
class AnimationPlayer(
    private val resolver: AnimationResolver,
    private val length: (String) -> Long?,
    private val settings: () -> AnimationSettings,
    private val random: RandomSource,
) {
    // The loop that plays; null when nothing does or a one-shot has taken its place.
    private var loop: String? = null
    private var heldUntil = 0L
    private var variantUntil = 0L
    private var nextVariant: Long? = null

    /** The command of the tick [now], or null when the model goes on as it is. */
    fun tick(
        now: Long,
        pose: Pose,
        motion: Motion,
    ): AnimationCommand? {
        if (now < heldUntil) return null
        val base = pose.animation ?: motion.animation
        val standsIdle = motion == Motion.STAND && base == Motion.STAND.animation
        if (!standsIdle) {
            variantUntil = 0
            nextVariant = null
        }
        val variant = if (standsIdle) variant(now, pose) else null
        // A variant that plays is left alone.
        return variant ?: if (now < variantUntil) null else loop(resolver.resolve(base, pose.mood))
    }

    /**
     * Plays an entry or exit animation once and holds the loop back until it ends, but not longer than the timeout.
     * Null when the model does not have it.
     */
    fun once(
        now: Long,
        name: String,
        mood: String? = null,
    ): AnimationCommand? {
        val found = resolver.find(name, mood) ?: return null
        heldUntil = now + capped(found)
        loop = null
        return AnimationCommand(found, once = true)
    }

    /** The ticks a transition waits for the animation [name]; 0 when the model does not have it. */
    fun wait(
        name: String,
        mood: String? = null,
    ): Long = resolver.find(name, mood)?.let(::capped) ?: 0

    private fun capped(name: String): Long = minOf(length(name) ?: 0, settings().timeout.ticks)

    private fun loop(wanted: String?): AnimationCommand? {
        if (wanted == loop) return null
        loop = wanted
        return AnimationCommand(wanted)
    }

    private fun variant(
        now: Long,
        pose: Pose,
    ): AnimationCommand? {
        val due = nextVariant ?: (now + interval()).also { nextVariant = it }
        if (now < due) return null
        val variants = resolver.idleVariants(pose.idleVariants, pose.mood)
        val picked = if (variants.isEmpty()) null else variants[random.nextInt(variants.size)]
        val end = now + (picked?.let(length) ?: 0)
        nextVariant = end + interval()
        return picked?.let {
            variantUntil = end
            loop = null
            AnimationCommand(it, once = true)
        }
    }

    private fun interval(): Long {
        val every = settings().idleVariantsEvery
        return every.from.ticks + random.nextInt((every.to.ticks - every.from.ticks + 1).toInt())
    }
}
