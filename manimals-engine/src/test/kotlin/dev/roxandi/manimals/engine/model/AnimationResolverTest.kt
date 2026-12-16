package dev.roxandi.manimals.engine.model

import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.manimals.testkit.testModels
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private fun of(model: String) = testModels.single { it.name == model }.animations.toSet()

class AnimationResolverTest {
    private val quadruped = AnimationResolver(of("test_quadruped"))
    private val bird = AnimationResolver(of("test_bird"))

    @Test
    fun `table of cases on the test models`() {
        listOf(
            Triple(quadruped, "walk" to null, "walk"),
            Triple(quadruped, "walk" to "scared", "walk_scared"),
            Triple(quadruped, "walk" to "calm", "walk"),
            // The variant of the mood is looked for on every link of the chain.
            Triple(quadruped, "run" to "scared", "walk_scared"),
            Triple(quadruped, "run" to null, "walk"),
            Triple(quadruped, "ride_gallop" to "scared", "walk_scared"),
            Triple(quadruped, "ride_trot" to null, "walk"),
            Triple(quadruped, "ride_walk" to null, "walk"),
            Triple(quadruped, "ride_idle" to null, "idle"),
            Triple(quadruped, "fly" to null, "idle"),
            Triple(quadruped, "lie_down" to "scared", "lie_down"),
            Triple(bird, "run" to null, "walk"),
            Triple(bird, "glide" to null, "fly"),
            Triple(bird, "fly" to null, "fly"),
            Triple(bird, "swim" to "scared", "idle"),
            Triple(bird, "lay_egg" to null, "lay_egg"),
        ).forEach { (resolver, asked, expected) ->
            assertEquals(expected, resolver.resolve(asked.first, asked.second), "$asked")
        }
    }

    @Test
    fun `the species renames animations of the model and replaces links of the chain`() {
        val chicken =
            AnimationResolver(
                setOf("idle", "peck", "walk", "fly"),
                renames = mapOf("peck" to "eat", "flap" to "jump"),
                fallback = mapOf("run" to "fly", "swim" to "dive", "dive" to "swim"),
            )

        assertEquals("peck", chicken.resolve("eat"))
        assertEquals("peck", chicken.find("peck"))
        // The model has no `flap`, so the rename gives nothing.
        assertEquals("idle", chicken.resolve("jump"))
        assertEquals("fly", chicken.resolve("run"))
        assertEquals("idle", chicken.resolve("swim"))
    }

    @Test
    fun `a model without idle has nothing for an unknown name`() {
        assertNull(AnimationResolver(setOf("walk")).resolve("eat"))
    }

    @Test
    fun `idle variants are those the model has`() {
        val horse = AnimationResolver(setOf("idle", "idle2", "idle9", "idle10", "snort"))

        assertEquals(listOf("idle2", "idle9", "snort"), horse.idleVariants(listOf("snort", "tail_swish", "idle2")))
    }
}

class AnimationPlayerTest {
    private val lengths = mapOf("idle2" to 30L, "idle3" to 30L, "stand_up" to 200L, "lie_down" to 10L)
    private val settings = AnimationSettings(idleVariantsEvery = ValueRange(Ticks(100), Ticks(100)))

    private fun player(
        vararg animations: String,
        seed: Long = 1,
        of: AnimationSettings = settings,
    ) = AnimationPlayer(AnimationResolver(animations.toSet()), lengths::get, { of }, SeededRandom(seed))

    private fun play(name: String?) = AnimationCommand(name)

    private fun once(name: String) = AnimationCommand(name, once = true)

    @Test
    fun `a command comes out only when the animation changes`() {
        val player = player("idle", "walk")

        assertEquals(play("idle"), player.tick(1, Pose(), Motion.STAND))
        assertNull(player.tick(2, Pose(), Motion.STAND))
        assertEquals(play("walk"), player.tick(3, Pose(), Motion.WALK))
        // The model has no run, so nothing changes.
        assertNull(player.tick(4, Pose(), Motion.RUN))
        assertEquals(play("idle"), player.tick(5, Pose(animation = "idle"), Motion.WALK))
    }

    @Test
    fun `a model without a fitting animation is stopped`() {
        val player = player("walk")

        assertNull(player.tick(1, Pose(), Motion.STAND))
        assertEquals(play("walk"), player.tick(2, Pose(), Motion.WALK))
        assertEquals(play(null), player.tick(3, Pose(), Motion.STAND))
    }

    @Test
    fun `a one-shot holds the loop for its length, at most the timeout`() {
        val player = player("idle", "lie_down", "stand_up", "chew")

        assertNull(player.once(1, "sit"))
        assertEquals(once("lie_down"), player.once(1, "lie_down"))
        assertNull(player.tick(10, Pose("chew"), Motion.STAND))
        assertEquals(play("chew"), player.tick(11, Pose("chew"), Motion.STAND))

        assertEquals(once("stand_up"), player.once(20, "stand_up"))
        assertNull(player.tick(79, Pose("chew"), Motion.STAND))
        // The same loop is sent again: the one-shot took its place.
        assertEquals(play("chew"), player.tick(80, Pose("chew"), Motion.STAND))

        assertEquals(10, player.wait("lie_down"))
        assertEquals(60, player.wait("stand_up"))
        assertEquals(0, player.wait("sit"))
        // An animation of an unknown length is not waited for.
        assertEquals(0, player.wait("chew"))
    }

    @Test
    fun `a standing animal plays a variant every interval and goes back to idle`() {
        val player = player("idle", "idle2")

        assertEquals(play("idle"), player.tick(0, Pose(), Motion.STAND))
        assertNull(player.tick(99, Pose(), Motion.STAND))
        assertEquals(once("idle2"), player.tick(100, Pose(), Motion.STAND))
        assertNull(player.tick(129, Pose(), Motion.STAND))
        assertEquals(play("idle"), player.tick(130, Pose(), Motion.STAND))
        assertNull(player.tick(229, Pose(), Motion.STAND))
        assertEquals(once("idle2"), player.tick(230, Pose(), Motion.STAND))
    }

    @Test
    fun `moving cuts a variant off and starts the interval again`() {
        val player = player("idle", "idle2", "walk")
        player.tick(0, Pose(), Motion.STAND)
        player.tick(100, Pose(), Motion.STAND)

        assertEquals(play("walk"), player.tick(101, Pose(), Motion.WALK))
        assertEquals(play("idle"), player.tick(102, Pose(), Motion.STAND))
        assertNull(player.tick(201, Pose(), Motion.STAND))
        assertEquals(once("idle2"), player.tick(202, Pose(), Motion.STAND))
    }

    @Test
    fun `no variants outside idle and none without any`() {
        val sleeper = player("idle", "idle2", "sleep")
        sleeper.tick(0, Pose("sleep"), Motion.STAND)
        assertNull(sleeper.tick(500, Pose("sleep"), Motion.STAND))

        val plain = player("idle")
        plain.tick(0, Pose(), Motion.STAND)
        assertNull(plain.tick(100, Pose(), Motion.STAND))
        assertNull(plain.tick(200, Pose(), Motion.STAND))
    }

    @Test
    fun `variants are picked evenly within the interval`() {
        val every = ValueRange(Ticks(100), Ticks(200))
        val player = player("idle", "idle2", "idle3", of = AnimationSettings(idleVariantsEvery = every))
        val starts =
            (0L..200_000L).mapNotNull { now ->
                player.tick(now, Pose(), Motion.STAND)?.takeIf { it.once }?.let { now to it.name }
            }

        val gaps = starts.zipWithNext { first, second -> second.first - first.first }
        assertTrue(gaps.all { it in 130..230 }, "${gaps.minOrNull()}..${gaps.maxOrNull()}")
        assertEquals(180.0, gaps.average(), 5.0)
        val share = starts.count { it.second == "idle2" } / starts.size.toDouble()
        assertEquals(0.5, share, 0.05)
    }

    @Test
    fun `the motion follows the speed, water and flight`() {
        val defaults = AnimationSettings()

        listOf(
            Triple(0.0, false to false, Motion.STAND),
            Triple(0.05, false to false, Motion.WALK),
            Triple(0.2, false to false, Motion.RUN),
            Triple(0.2, true to true, Motion.SWIM),
            Triple(0.05, false to true, Motion.FLY),
            Triple(0.0, false to true, Motion.HOVER),
        ).forEach { (speed, place, expected) ->
            assertEquals(expected, defaults.motion(speed, place.first, place.second), "$speed $place")
        }
    }
}
