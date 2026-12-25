package dev.roxandi.manimals.engine.emotion

import dev.roxandi.manimals.engine.random.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class EmotionsTest {
    private val emotions = Emotions()

    @Test
    @Tag("R-PERS-01")
    fun `an animal has the five axes of character`() {
        assertEquals(
            listOf("bravery", "aggression", "sociability", "curiosity", "docility"),
            Personality.AXES,
        )
    }

    @Test
    @Tag("R-PERS-02")
    fun `an axis is rolled around the mean of the species and stays inside 0 and 1`() {
        val means = mapOf("bravery" to 0.2, "sociability" to 0.9)
        val rolled = Personality.roll(means, Personality.DEFAULT_SPREAD, SeededRandom(3))
        assertEquals(Personality.AXES.toSet(), rolled.keys)
        assertTrue(rolled.getValue("bravery") in 0.05..0.35)
        assertTrue(rolled.getValue("sociability") in 0.75..1.0)
        // The axes the species does not set are rolled around 0.5.
        assertEquals(0.5, Personality.roll(emptyMap(), 0.0, SeededRandom(3)).getValue("curiosity"))
        // Every roll stays inside the bounds, even with a spread wider than the axis.
        repeat(200) {
            val wide = Personality.roll(means, 2.0, SeededRandom(it.toLong()))
            assertTrue(wide.values.all { value -> value in 0.0..1.0 })
        }
    }

    @Test
    @Tag("R-PERS-02")
    fun `the roll of an animal is the same on every load`() {
        val means = mapOf("bravery" to 0.4)
        assertEquals(
            Personality.roll(means, 0.15, SeededRandom(7)),
            Personality.roll(means, 0.15, SeededRandom(7)),
        )
        assertNotEquals(
            Personality.roll(means, 0.15, SeededRandom(7)),
            Personality.roll(means, 0.15, SeededRandom(8)),
        )
    }

    @Test
    @Tag("R-PERS-03")
    fun `the label takes the two axes furthest from the middle`() {
        val words = mapOf("bravery" to "пугливая", "docility" to "ласковая", "curiosity" to "любопытная")
        assertEquals(
            "пугливая и ласковая",
            Personality.label(mapOf("bravery" to 0.1, "docility" to 0.9, "curiosity" to 0.55), words, " и "),
        )
        // The default table is English, and the nearest axis is left out.
        assertEquals(
            "friendly and brave",
            Personality.label(mapOf("bravery" to 0.2, "sociability" to 0.9, "docility" to 0.4)),
        )
        assertEquals("brave", Personality.label(mapOf("bravery" to 0.9)))
        assertEquals(null, Personality.label(emptyMap()))
    }

    @Test
    @Tag("R-EMO-01")
    fun `a strength halves every half-life`() {
        val state = EmotionState(mapOf("fear" to 1.0), at = 100)
        assertEquals(1.0, emotions.strength(state, "fear", 100))
        assertEquals(0.5, emotions.strength(state, "fear", 700), 1e-9)
        assertEquals(0.25, emotions.strength(state, "fear", 1_300), 1e-9)
        // A different half-life of an emotion changes only that emotion.
        val slow = Emotions(MoodSettings(halfLives = mapOf("fear" to 1_200)))
        assertEquals(0.5, slow.strength(state, "fear", 1_300), 1e-9)
        assertEquals(0.0, emotions.strength(EmotionState(), "fear", 100))
    }

    @Test
    @Tag("R-EMO-01")
    fun `the decay falls every half-life and ends at zero`() {
        val state = EmotionState(mapOf("fear" to 0.9), at = 0)
        var previous = 1.0
        var now = 0L
        repeat(60) {
            val strength = emotions.strength(state, "fear", now)
            assertTrue(strength <= previous)
            previous = strength
            now += MoodSettings.DEFAULT_HALF_LIFE
        }
        assertEquals(0.0, emotions.strength(state, "fear", now))
    }

    @Test
    @Tag("R-EMO-01")
    fun `adding counts from the decayed strength and keeps it in 0 and 1`() {
        val state = EmotionState(mapOf("fear" to 0.8), at = 0)
        val added = emotions.add(state, "fear", 0.4, MoodSettings.DEFAULT_HALF_LIFE)
        assertEquals(0.8, emotions.strength(added, "fear", MoodSettings.DEFAULT_HALF_LIFE), 1e-9)
        assertEquals(1.0, emotions.add(state, "fear", 5.0, 0).strengths.getValue("fear"))
        assertEquals(0.0, emotions.add(state, "fear", -5.0, 0).strengths.getValue("fear"))
        assertEquals(
            mapOf("fear" to 0.8, "anger" to 0.3),
            emotions.add(state, "anger", 0.3, 0).strengths,
        )
    }

    @Test
    @Tag("R-EMO-02")
    fun `the strongest emotion above the threshold leads and calm is the rest`() {
        val state =
            EmotionState(
                mapOf("fear" to 0.6, "anger" to 0.4, "joy" to 0.1),
                at = 0,
            )
        assertEquals("fear", emotions.leading(state, bravery = 0.5, now = 0))
        assertEquals("calm", emotions.leading(EmotionState(mapOf("joy" to 0.1)), bravery = 0.5, now = 0))
        assertEquals("calm", emotions.leading(EmotionState(), bravery = 0.5, now = 0))
        // A tie goes to the first by name.
        assertEquals(
            "anger",
            emotions.leading(EmotionState(mapOf("fear" to 0.5, "anger" to 0.5)), bravery = 0.5, now = 0),
        )
        // Both decay with the same half-life, so the calmer animal later has no leading emotion.
        assertEquals("calm", emotions.leading(state, bravery = 0.5, now = 1_000))
        // A shorter half-life of fear lets anger lead.
        val quick = Emotions(MoodSettings(halfLives = mapOf("fear" to 60)))
        assertEquals("anger", quick.leading(state, bravery = 0.5, now = 500))
    }

    @Test
    @Tag("R-EMO-05")
    fun `fear turns into panic only for a coward`() {
        val direct = EmotionState(mapOf("panic" to 1.0, "joy" to 0.6))
        assertEquals("joy", emotions.leading(direct, bravery = 0.3, now = 0))
        assertEquals("panic", emotions.leading(direct, bravery = 0.1, now = 0))
        val afraid = EmotionState(mapOf("fear" to 0.9), at = 0)
        assertEquals("panic", emotions.leading(afraid, bravery = 0.1, now = 0))
        assertEquals("fear", emotions.leading(afraid, bravery = 0.3, now = 0))
        assertEquals("fear", emotions.leading(afraid, bravery = 0.9, now = 0))
        // Below the panic threshold a coward is only afraid.
        val uneasy = EmotionState(mapOf("fear" to 0.5), at = 0)
        assertEquals("fear", emotions.leading(uneasy, bravery = 0.1, now = 0))
        // A stronger emotion leads over fear that is not yet panic.
        val angry = EmotionState(mapOf("fear" to 0.5, "anger" to 0.7), at = 0)
        assertEquals("anger", emotions.leading(angry, bravery = 0.1, now = 0))
    }

    @Test
    @Tag("R-EMO-01")
    fun `a zero half-life keeps a strength, a negative one fades and a tiny one ends at zero`() {
        val keep = Emotions(MoodSettings(halfLives = mapOf("fear" to 0, "anger" to 0)))
        val state = EmotionState(mapOf("fear" to 0.5, "anger" to -1.0), at = 0)
        assertEquals(0.5, keep.strength(state, "fear", 600))
        assertEquals(0.0, keep.strength(state, "anger", 600))
        val tiny = EmotionState(mapOf("fear" to 1e-7), at = 0)
        assertEquals(0.0, emotions.strength(tiny, "fear", MoodSettings.DEFAULT_HALF_LIFE))
    }
}
