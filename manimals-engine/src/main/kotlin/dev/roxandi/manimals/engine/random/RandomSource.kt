package dev.roxandi.manimals.engine.random

/** The only source of randomness for game logic. An individual has its own source, made from its seed (R-TIME-03). */
interface RandomSource : dev.roxandi.quill.core.RandomSource {
    override fun fork(key: Long): RandomSource = stream(key)

    /** Uniform in `[0, 1)`. */
    override fun nextDouble(): Double

    /** Uniform in `[0, bound)`; [bound] is positive. */
    override fun nextInt(bound: Int): Int

    /**
     * The stream of one event. It depends only on the seed of this source and [event], not on earlier draws,
     * so an outcome already rolled stays the same after a restart.
     */
    fun stream(event: Long): RandomSource
}
