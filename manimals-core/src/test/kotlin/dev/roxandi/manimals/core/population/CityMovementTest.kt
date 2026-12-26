package dev.roxandi.manimals.core.population

import dev.roxandi.manimals.api.AnimalPathEvent
import dev.roxandi.manimals.api.Navigator
import dev.roxandi.manimals.api.PathResult
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.testkit.FakeModelBackend
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.bukkit.Material
import org.bukkit.entity.Pig
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerResourcePackStatusEvent
import org.bukkit.util.Vector
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.io.path.readText
import kotlin.io.path.writeText

@Tag("MA-S08")
class CityMovementTest : PopulationFixture() {
    private val outcomes = mutableListOf<PathResult>()

    private fun residents(
        mode: String,
        behavior: String,
        crowd: Boolean = false,
    ): List<Pig> {
        val pack = UUID(1, 2)
        // Check both impulses on the same tick, independent of host load and the simulation time budget.
        val config = "model_readiness: { pack_id: '$pack' }\nsimulation: { budget: { max_ms: 5000 } }"
        root.resolve("config.yml").writeText(config)
        root.resolve("species/drake.yml").writeText(
            """
            body: { type: carrier, hitbox: { width: 0.6, height: 0.8 }, movement: $mode }
            model: { stages: { adult: { model: test_bird } } }
            behavior:
            """.trimIndent() + "\n" + behavior.trimIndent().prependIndent("  "),
        )
        core.models = FakeModelBackend()
        configure(yaml.replace("horse", "drake").replace("breeds: {arab: 3}", "").replace("1..2", "2..2"))
        root.resolve("profiles/ambient.yml").writeText(
            "lifecycle: ephemeral\ncapabilities: {behavior: true, simulation: true}" +
                if (crowd) "\npolicies: {lod: crowd}" else "",
        )
        val report = core.reload()
        assertFalse(report.failed, report.diagnostics.toString())
        floor()
        val player = mock.addPlayer()
        player.teleport(location)
        val loaded = PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED
        PlayerResourcePackStatusEvent(player, pack, loaded).callEvent()
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun path(event: AnimalPathEvent) {
                    outcomes += event.result
                }
            },
            plugin,
        )
        advance(8)
        return world.entities.filterIsInstance<Pig>().also { assertEquals(2, it.size, logs.toString()) }
    }

    private fun advance(count: Int) =
        runBlocking {
            withTimeout(5_000) {
                repeat(count) {
                    core.runServerTick()
                    mock.scheduler.waitAsyncTasksFinished()
                    mock.scheduler.performOneTick()
                    // A completed worker can still have an entity callback queued for the next tick.
                    while (world.entities.any { core.brainOf(it)?.deciding == true }) {
                        delay(1)
                        mock.scheduler.performOneTick()
                    }
                }
            }
        }

    @Test
    fun `ground residents use their own anchor and give up once after recovery`() {
        val bodies = residents("ground", RETURN)
        val body = bodies.first()
        val at = body.location
        body.teleport(at.clone().add(0.0, 0.0, 2.0))
        val animal = checkNotNull(core.animals().get(body))
        core.control().emit(animal, "signal", mapOf("name" to "noise"))
        advance(8)
        assertTrue(body.velocity.z < 0, logs.toString())
        assertEquals(0.0, body.velocity.y)
        advance(115)
        assertEquals(Vector(), body.velocity)
        assertEquals(1, outcomes.count { it == PathResult.NoPath })
        assertTrue(core.navigation().searches < 20)
        assertEquals(
            "activity/rest",
            core
                .brainOf(body)
                ?.snapshot()
                ?.regions
                ?.get("activity")
                ?.last()
                ?.path,
        )
    }

    @Test
    fun `crowd hover follows a route between decisions and stops on a new flight restriction`() {
        val body = residents("hover", RETURN, crowd = true).first()
        val animal = checkNotNull(core.animals().get(body))
        body.teleport(body.location.add(0.0, 3.0, 0.0))
        core.control().emit(animal, "signal", mapOf("name" to "noise"))
        repeat(50) { if (body.velocity.y == 0.0) advance(1) }
        assertTrue(body.velocity.y < 0, logs.toString())
        assertFalse(body.hasGravity())
        core.profiles().restrict { _, action, at ->
            action != ProfileAction.FLIGHT || at.blockY != 7
        }
        advance(4)
        assertEquals(Vector(), body.velocity)
        assertTrue(body.hasGravity())
        assertEquals(1, outcomes.count { it == PathResult.NoPath })
    }

    @Test
    fun `a named roof cannot be shared and a removed anchor is never replaced with the nearest one`() {
        val bodies = residents("flying", RETURN.replace("target=roost", "target=roost, name=arch"))
        val body = bodies.single { it.location.blockX == 24 }
        val animal = checkNotNull(core.animals().get(body))
        core.control().emit(animal, "signal", mapOf("name" to "noise"))
        advance(10)
        assertEquals(1, outcomes.count { it == PathResult.NoPath })
        assertEquals(Vector(), body.velocity)
        bodies.single { it !== body }.teleport(body.location.add(0.0, 3.0, 0.0))
        core.control().emit(animal, "signal", mapOf("name" to "noise"))
        advance(8)
        assertTrue(body.velocity.x > 0.0, logs.toString())
        file.writeText(file.readText().replace("arch:", "other:"))
        assertFalse(core.reload().failed)
        advance(10)
        assertEquals(Vector(), body.velocity)
        assertTrue(outcomes.count { it == PathResult.NoPath } >= 2)
    }

    @Test
    fun `a navigator callback cannot keep steering or probe the world after returning`() {
        val body = residents("flying", RETURN).first()
        val animal = checkNotNull(core.animals().get(body))
        body.teleport(body.location.add(0.0, 3.0, 0.0))
        lateinit var probe: () -> Boolean
        core.navigator(
            Navigator { start, _, clear ->
                probe = { clear(start) }
                error("unavailable")
            },
        )
        core.control().emit(animal, "signal", mapOf("name" to "noise"))
        advance(15)
        assertFalse(probe())
        assertEquals(Vector(), body.velocity)
        assertEquals(1, outcomes.count { it == PathResult.NoPath })
    }

    @Test
    fun `transport does not reach a flock member that left the signal radius`() {
        val bodies = residents("flying", RETURN)
        val far = bodies.last()
        far.teleport(far.location.add(0.0, 14.0, 0.0))
        val animal = checkNotNull(core.animals().get(bodies.first()))
        core.control().emit(animal, "signal", mapOf("name" to "transport"))
        advance(12)
        assertTrue(bodies.first().velocity.y > 0.0)
        assertEquals(Vector(), far.velocity)
        assertEquals(1, core.navigation().flockScans)
    }

    @Test
    fun `transport reaches the admission flock and landing rechecks the floor`() {
        val bodies = residents("flying", RETURN)
        val body = bodies.first()
        val at = body.location
        val animal = checkNotNull(core.animals().get(body))
        core.control().emit(animal, "signal", mapOf("name" to "transport"))
        advance(12)
        assertTrue(bodies.all { it.velocity.y > 0 }, "$logs ${bodies.map { it.velocity }}")
        assertEquals(1, core.navigation().flockScans)
        bodies.forEach { it.teleport(it.location.add(0.0, 2.0, 0.0)) }
        advance(36)
        assertTrue(bodies.all { it.velocity.y < 0 }, "$logs ${bodies.map { it.velocity }}")
        at
            .clone()
            .subtract(0.0, 1.0, 0.0)
            .block.type = Material.AIR
        bodies.last().teleport(bodies.last().location.subtract(0.0, 2.0, 0.0))
        advance(6)
        assertEquals(Vector(), body.velocity)
        assertEquals(1, outcomes.count { it == PathResult.Reached })
        assertEquals(1, outcomes.count { it == PathResult.NoPath })
    }

    private companion object {
        const val RETURN = """
            regions:
              activity:
                initial: rest
                states:
                  rest:
                    goal: stop
                    transitions:
                      - on: signal{name=transport} -> alarm
                      - on: signal{name=noise} -> return
                      - on: signal{name=depart} -> escape
                      - on: player_group{r=6} -> alarm
                      - on: player_near{r=3} -> alarm
                      - on: sense{tag=#predator, r=10} -> alarm
                      - on: night -> return
                      - on: weather_change -> return
                  alarm:
                    on_enter:
                      - signal{name=depart} @flock{r=12}
                    after: 1t -> escape
                  escape:
                    goal: flee{height=3, r=6}
                    after: 2s -> return
                  return:
                    goal: move_to{target=roost}
                    transitions:
                      - on: goal_done -> rest
                      - on: no_path -> rest
        """
    }
}
