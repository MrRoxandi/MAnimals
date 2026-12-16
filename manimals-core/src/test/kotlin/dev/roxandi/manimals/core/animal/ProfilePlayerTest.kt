package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimationLayer
import dev.roxandi.manimals.api.AnimationProfile
import dev.roxandi.manimals.api.ClipMarker
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.engine.model.AnimationSettings
import dev.roxandi.manimals.engine.model.Pose
import org.bukkit.Location
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit

class ProfilePlayerTest {
    private val server = MockBukkit.mock()
    private val body = server.addPlayer()

    @AfterEach
    fun close() = MockBukkit.unmock()

    @Test
    fun `a ground action uses the profile contact point without a model`() {
        val events = mutableListOf<String>()
        val profile =
            AnimationProfile(
                mapOf("ground.eat" to "peck", "ground.idle" to "rest", "ground.idle_hurt" to "flinch"),
                markers =
                    mapOf(
                        "peck" to listOf(ClipMarker(1, "start"), ClipMarker(6, "contact")),
                        "flinch" to listOf(ClipMarker(0, "hurt")),
                    ),
                idleVariants = listOf("preen"),
            )
        val player =
            ProfilePlayer(body, MovementClass.GROUND, profile, null, { AnimationSettings() }, 1, 0, events::add)
        assertEquals(6, player.contact("ground.eat"))
        assertEquals(null, player.contact("unknown"))
        player.tick(1)
        player.once(1, "missing")
        player.once(1, "ground.eat")
        player.tick(5)
        assertEquals(listOf("start"), events)
        body.noDamageTicks = 5
        player.tick(7)
        player.tick(7)
        assertEquals(listOf("start", "contact", "hurt"), events)
    }

    @Test
    fun `without a renderer air movement mood and timed actions still emit markers`() {
        val roles = listOf("air.idle", "air.move", "air.ascend", "air.descend", "air.move_fear", "call")
        val events = mutableListOf<String>()
        val profile =
            AnimationProfile(
                roles.associateWith { it },
                layers = mapOf("look" to AnimationLayer("turn", setOf("head"), setOf("air.move"), 1, 5)),
                markers = roles.associateWith { listOf(ClipMarker(0, it)) },
                speeds = mapOf("air.move" to 3.0),
            )
        val player =
            ProfilePlayer(body, MovementClass.FLYING, profile, null, { AnimationSettings() }, 1, 0, events::add)
        val start = body.location

        fun step(
            t: Long,
            at: Location,
        ) {
            body.teleport(at)
            player.tick(t)
        }
        player.tick(1)
        step(2, start.clone().add(1.0, 0.0, 0.0))
        step(3, start.clone().add(1.0, 1.0, 0.0))
        step(4, start)
        player.pose = Pose(mood = "fear")
        step(5, start.clone().add(1.0, 0.0, 0.0))
        player.once(5, "call")
        assertEquals(roles, events)
    }
}
