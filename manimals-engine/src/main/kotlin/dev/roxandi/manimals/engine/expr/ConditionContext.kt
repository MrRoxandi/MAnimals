package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.random.RandomSource

// The engine does not limit radii: the implementation of the words has to.

/** The data of one animal for one evaluation. The engine never keeps it. */
interface ConditionContext {
    /** The source of the animal, for `random()` (R-EXP-07). */
    val random: RandomSource

    /**
     * The value of a registered word: a number, a Boolean or a String of the registered type, or null if the
     * animal has none. [args] are numbers (Double) and names; a tag comes as `#name`. Ids of the game, such as
     * blocks and biomes, are given and received without the `minecraft:` namespace.
     *
     * An implementation only reads, returns quickly and bounds its own work: a radius comes straight from a
     * config and may be huge.
     */
    fun value(
        name: String,
        args: List<Any>,
    ): Any?
}
