package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimationProfile
import dev.roxandi.manimals.api.ClipMarker
import dev.roxandi.manimals.api.Transition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SequenceTest {
    @Test
    fun `urgent transitions cancel pending markers and ignore sync`() {
        val profile =
            AnimationProfile(
                mapOf("ground.fear" to "bolt"),
                transitions = mapOf("* -> ground.fear" to Transition(interrupt = true, sync = true)),
                markers = mapOf("eat" to listOf(ClipMarker(5, "contact"))),
            )
        val sequence = ClipSequence(profile, mapOf("eat" to 10L))
        sequence.once(1, "eat", 10) { error(it.event) }
        assertEquals("bolt", sequence.step(3, "ground.fear", 1f) { error(it.event) }?.clip)
        assertEquals(null, sequence.step(8, "ground.fear", 1f) { error(it.event) })
    }

    @Test
    fun `steps recur across loops and a synced gait waits for the next boundary`() {
        val profile =
            AnimationProfile(
                mapOf("ground.walk" to "walk"),
                transitions = mapOf("ground.walk -> ground.run" to Transition(sync = true)),
                markers = mapOf("walk" to listOf(ClipMarker(2, "step"))),
            )
        val sequence = ClipSequence(profile, mapOf("walk" to 10L))
        val events = mutableListOf<String>()

        fun step(
            t: Long,
            role: String,
        ) = sequence.step(t, role, 1f) { events.add(it.event) }
        step(0, "ground.walk")
        step(13, "ground.walk")
        assertEquals(listOf("step", "step"), events)
        assertEquals(null, step(14, "ground.run"))
        assertEquals("ground.run", step(20, "ground.run")?.clip)
    }

    @Test
    fun `skipped ticks cross a liftoff marker once even with no renderer`() {
        val profile =
            AnimationProfile(
                roles = mapOf("air.move" to "flap"),
                transitions = mapOf("ground -> air" to Transition("launch", 8, 2, 4)),
                markers = mapOf("launch" to listOf(ClipMarker(3, "liftoff"))),
            )
        val sequence = ClipSequence(profile)
        val events = mutableListOf<String>()

        fun step(
            t: Long,
            role: String,
        ) = sequence.step(t, role, 1f) { events.add(it.event) }
        step(0, "ground.walk")
        assertEquals("launch", step(1, "air.move")?.clip)
        step(3, "air.move")
        assertEquals(emptyList<String>(), events)
        assertEquals(4, step(10, "air.move")?.blend)
        step(11, "air.move")
        assertEquals(listOf("liftoff"), events)
    }
}
