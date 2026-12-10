package dev.roxandi.manimals.engine.life

/** The stage an animal rides, breeds and works in (R-LIFE-04). */
public const val ADULT: String = "adult"

/** The stage of an animal whose time is running out (R-LIFE-04). */
public const val OLD: String = "old"

/** One life stage of a species: [duration] in game ticks, null when the stage has no end (R-LIFE-01). */
public data class Stage(
    public val name: String,
    public val duration: Long? = null,
    public val scale: Double = 1.0,
)

/** A stage and the game ticks an animal has lived in it. */
public data class StageAge(
    public val stage: String,
    public val ticks: Long = 0,
)

/** Where an animal is after [Growth.advance], and whether it left a stage for it. */
public data class Grown(
    public val age: StageAge,
    public val changed: Boolean,
)

/**
 * The stages of one species and how an animal moves through them (R-LIFE-01). A spawned animal starts in the adult
 * stage when the species has one, otherwise in the first stage of the file. The ticks are carried past the end of a
 * stage into the next one, so a catch-up over a long gap ends where the ticks it stands for would have (R-SIM-06).
 */
public class Growth(
    public val stages: List<Stage>,
    start: String? = null,
) {
    init {
        require(stages.isNotEmpty()) { "a species needs at least one stage" }
    }

    private val start: Int =
        stages.indexOfFirst { it.name == start }.takeIf { it >= 0 }
            ?: stages.indexOfFirst { it.name == ADULT }.coerceAtLeast(0)

    /** The stage an animal of this species starts in. */
    public val startStage: Stage get() = stages[start]

    /** The position of [name] among [stages], or null when the species has no such stage. */
    public fun indexOf(name: String?): Int? = stages.indexOfFirst { it.name == name }.takeIf { it >= 0 }

    /** The age of an animal that was never aged: [stage] when the species has it, otherwise the start stage. */
    public fun age(
        stage: String?,
        ticks: Long = 0,
    ): StageAge = StageAge(stages[indexOf(stage) ?: start].name, ticks.coerceAtLeast(0))

    /** R-LIFE-01: the age after [ticks] more game ticks. */
    public fun advance(
        age: StageAge,
        ticks: Long,
    ): Grown {
        var at = indexOf(age.stage) ?: start
        val from = at
        var left = age.ticks.coerceAtLeast(0) + ticks.coerceAtLeast(0)
        var duration = stages[at].duration
        while (duration != null && left >= duration && at < stages.lastIndex) {
            left -= duration
            at++
            duration = stages[at].duration
        }
        // The last stage does not end; the age inside a stage that does is bounded by it.
        duration?.let { left = left.coerceAtMost(it) }
        return Grown(StageAge(stages[at].name, left), at != from)
    }

    /** R-LIFE-02: the scale of the model between this stage and the next, by the share of the stage lived. */
    public fun scale(age: StageAge): Double {
        val at = indexOf(age.stage) ?: start
        val here = stages[at]
        val next = stages.getOrNull(at + 1)
        val duration = here.duration?.takeIf { it > 0 }
        if (next == null || duration == null) return here.scale
        val share = (age.ticks.toDouble() / duration).coerceIn(0.0, 1.0)
        return here.scale + (next.scale - here.scale) * share
    }

    /**
     * R-LIFE-03: whether the animal has not grown up yet, so that feeding it a delicacy shortens its growth. A species
     * without an adult stage counts every stage but the last one as young.
     */
    public fun young(age: StageAge): Boolean {
        val at = indexOf(age.stage) ?: start
        val adult = stages.indexOfFirst { it.name == ADULT }
        return if (adult >= 0) at < adult else at < stages.lastIndex
    }
}

/**
 * How much a delicacy adds to the age of a young animal (R-LIFE-03). One mouthful gives [perMouthful] game ticks and a
 * day gives at most [perDay], so a bucket of treats cannot replace days of growth.
 */
public class FeedBonus(
    private val perMouthful: Long,
    private val perDay: Long,
) {
    /**
     * The ticks a mouthful eaten on game day [day] adds; [storedDay] and [given] are the bonus the animal had before,
     * so a day that has passed starts its own allowance.
     */
    public fun grant(
        day: Long,
        storedDay: Long?,
        given: Long,
    ): Long {
        val used = if (storedDay == day) given else 0
        return minOf(perMouthful, perDay - used).coerceAtLeast(0)
    }
}

/** R-LIFE-04: riding needs an adult, unless the stage itself says that it may be ridden. */
public fun canRide(
    stage: String?,
    allowed: Boolean?,
): Boolean = allowed ?: (stage == ADULT)

/** R-LIFE-04: a value of an old animal is multiplied by [oldAge]; every other stage keeps it. */
public fun atOldStage(
    stage: String?,
    oldAge: Double,
): Double = if (stage == OLD) oldAge else 1.0
