package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ModelClip
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AnimationProfileTest {
    @Test
    fun `a masked channel and a timed transition coexist on a breed restricted look`() {
        val skin = CompiledSkin("snow", breeds = setOf("fan"))
        assertFalse(skin.allows(null))
        assertTrue(skin.allows("fan"))
        assertTrue(CompiledSkin("gray").allows(null))
        val profile =
            AnimationProfile(
                roles = mapOf("ground.walk" to "walk"),
                transitions = mapOf("ground -> air" to Transition("launch", 8, 2, 4)),
                layers = mapOf("look" to AnimationLayer("turn", setOf("head"), setOf("ground.walk"), 2)),
                markers = mapOf("launch" to listOf(ClipMarker(3, "liftoff"))),
            )
        val layer = profile.layers.getValue("look")
        val clip = ModelClip(layer.clip, bones = layer.bones, priority = layer.priority)
        assertEquals(1f, clip.speed())
        assertEquals(setOf("head"), clip.bones)
        assertTrue(
            profile.transitions.values
                .single()
                .duration >
                profile.markers
                    .getValue("launch")
                    .single()
                    .tick,
        )
    }
}
