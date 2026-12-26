package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.LodPolicy
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.simulation.SimulationSettings
import dev.roxandi.manimals.core.time.NanoClock
import dev.roxandi.manimals.core.time.ServerGameClock
import dev.roxandi.manimals.testkit.SeededRandom
import io.mockk.every
import io.mockk.mockk
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Mob
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock

private object Immediate : AnimalScheduler {
    override fun runOnEntity(
        entity: Entity,
        task: () -> Unit,
    ) = task()

    override fun runOnEntityLater(
        entity: Entity,
        delay: Long,
        task: () -> Unit,
    ) = task()

    override fun runAtRegion(
        location: Location,
        task: () -> Unit,
    ) = task()

    override fun runAsync(task: () -> Unit) = task()

    override fun runGlobal(task: () -> Unit) = task()

    override fun runGlobalRepeating(
        period: Long,
        task: () -> Unit,
    ) = Unit
}

private val HORSE = NamespacedId.of("horse")

// A player this far from the horse is no player at all for the levels of detail.
private const val FAR = 500.0

class LodTest {
    private val horse =
        CompiledSpecies(
            id = HORSE,
            name = null,
            body = BodySpec.Vanilla(EntityType.HORSE),
            movement = MovementClass.GROUND,
            stages = emptyList(),
            modules = emptyList(),
            animations = emptyMap(),
            animationFallback = emptyMap(),
            tags = emptySet(),
            genes = emptyMap(),
            personality = emptyMap(),
            breeds = emptyMap(),
            cosmeticSlots = emptyMap(),
            maxAttached = null,
            removedGoals = emptySet(),
        )
    private val service =
        object : Species {
            override fun get(id: NamespacedId): CompiledSpecies? = horse.takeIf { id == HORSE }

            override fun all(): Collection<CompiledSpecies> = listOf(horse)
        }
    private val clock = ServerGameClock().apply { advance(1_000) }
    private val codec = IndividualCodec()
    private var settings = SimulationSettings()

    // What the module saw: the levels of its ticks and the steps of its catch-ups.
    private val levels = mutableListOf<Lod>()
    private val steps = mutableListOf<Long>()
    private val catchUps = mutableListOf<Long>()
    private val forgotten = mutableListOf<java.util.UUID>()
    private var beforeTurn: (SimulationTurn) -> Unit = {}
    private val crowd =
        AnimalProfile("crowd", setOf("simulation", "test:recorder"), lod = LodPolicy.CROWD, pauseOffline = true)
    private val first =
        object : AnimalModule {
            override val id = NamespacedId.of("test", "first")

            override fun onSimulate(turn: SimulationTurn) = beforeTurn(turn)
        }
    private val recorder =
        object : AnimalModule {
            override val id = NamespacedId.of("test", "recorder")

            override fun onForget(animal: dev.roxandi.manimals.api.Animal) {
                forgotten += animal.id
            }

            override fun onSimulate(turn: SimulationTurn) {
                if (turn.catchUp) {
                    catchUps += turn.elapsed
                } else {
                    levels += turn.lod
                    steps += turn.elapsed
                }
            }
        }

    private lateinit var mock: ServerMock
    private lateinit var world: BodyWorld
    private lateinit var binder: AnimalBinder
    private lateinit var spawner: CoreSpawner

    @Test
    @Tag("MA-S02")
    fun `offline checkpoints discard sleeping time on both explicit save and unload`() {
        val owner = mock.addPlayer()
        val bond = mockk<Taming>()
        every { bond.owner(any()) } returns owner.uniqueId
        val taming =
            object : AnimalModule, Taming by bond {
                override val id = NamespacedId.of("taming")
            }
        val paused = AnimalProfile("paused", setOf("simulation", "taming", "test:recorder"), pauseOffline = true)
        binder =
            AnimalBinder(
                service,
                codec,
                { _, _ -> },
                clock,
                Immediate,
                { 600 },
                {},
                modules = { listOf(taming, recorder) },
                profiles = { mapOf("legacy" to AnimalProfile.LEGACY, "paused" to paused) },
            )
        val body = spawn()
        check(binder.policies.change(checkNotNull(binder.get(body)), "paused"))
        clock.advance(5)
        binder.save(body)
        assertEquals(listOf(5L), steps)
        check(owner.disconnect())
        clock.advance(100)
        binder.save(body)
        clock.advance(200)
        binder.release(body)
        assertEquals(listOf(5L), steps)
        clock.advance(300)
        binder.bind(body)
        assertEquals(emptyList<Long>(), catchUps)
        every { bond.owner(any()) } returns null
        clock.advance(7)
        binder.save(body)
        assertEquals(listOf(5L, 7L), steps)
    }

    @Test
    @Tag("R-SIM-10")
    fun `a stalled region gets one pending turn and a rebound body rejects old work`() {
        val pending = mutableListOf<() -> Unit>()
        val delayed =
            object : AnimalScheduler by Immediate {
                override fun runOnEntity(
                    entity: Entity,
                    task: () -> Unit,
                ) {
                    pending += task
                }
            }
        binder =
            AnimalBinder(
                service,
                codec,
                { _, _ -> },
                clock,
                delayed,
                { 1 },
                {},
                modules = { listOf(recorder) },
            )
        val body = spawn()
        binder.think(1)
        binder.think(2)
        assertEquals(1, pending.size)
        binder.release(body)
        binder.bind(body)
        pending.removeAt(0).invoke()
        assertEquals(0, levels.size)
        binder.think(3)
        pending.single().invoke()
        assertEquals(1, levels.size)
    }

    @BeforeEach
    fun setUp() {
        mock = MockBukkit.mock()
        world = BodyWorld(mock).also(mock::addWorld)
        binder =
            AnimalBinder(
                service,
                codec,
                { _, _ -> },
                clock,
                Immediate,
                { 600 },
                { },
                simulation = { settings },
                modules = { listOf(first, recorder) },
                profiles = { mapOf("legacy" to AnimalProfile.LEGACY, "crowd" to crowd) },
                nanos = NanoClock { 0L },
            )
        spawner = CoreSpawner(service, codec, SeededRandom(1)) { }
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun spawn(): Mob {
        val animal = checkNotNull(spawner.spawn(HORSE, Location(world, 0.0, 5.0, 0.0)))
        val body =
            world.entities.filterIsInstance<Mob>().single {
                codec.read(it.persistentDataContainer)?.id ==
                    animal.id
            }
        binder.bind(body)
        return body
    }

    @Test
    @Tag("MA-S02")
    fun `crowd caps detail filters modules and pauses unloaded simulation`() {
        val body = spawn()
        mock.addPlayer().teleport(body.location)
        var excluded = 0
        beforeTurn = { excluded++ }
        assertEquals(true, binder.policies.change(checkNotNull(binder.get(body)), "crowd"))
        binder.think(1)
        assertEquals(listOf(Lod.SIMPLE), levels)
        binder.release(body)
        clock.advance(100)
        binder.bind(body)
        assertEquals(emptyList<Long>(), catchUps)
        assertEquals(0, excluded)
        assertEquals("crowd", binder.get(body)?.profile?.id)
    }

    @Test
    @Tag("R-SIM-01")
    @Tag("R-SIM-02")
    @Tag("R-SIM-03")
    fun `a player who comes near raises the level of detail`() {
        spawn()
        val player = mock.addPlayer()
        player.teleport(Location(world, FAR, 5.0, FAR))
        binder.think(1)
        assertEquals(mapOf(Lod.SLEEPING to 1), binder.lodCounts())

        player.teleport(Location(world, 10.0, 5.0, 0.0))
        // A sleeping animal is looked at every 20 ticks, so the player is seen after that.
        binder.think(2)
        assertEquals(mapOf(Lod.SLEEPING to 1), binder.lodCounts())
        binder.think(21)
        assertEquals(mapOf(Lod.FULL to 1), binder.lodCounts())
    }

    @Test
    @Tag("R-SIM-01")
    fun `an animal at full detail looks for players once in full_check ticks`() {
        spawn()
        val player = mock.addPlayer()
        player.teleport(Location(world, 10.0, 5.0, 0.0))
        binder.think(1)
        assertEquals(mapOf(Lod.FULL to 1), binder.lodCounts())

        player.teleport(Location(world, FAR, 5.0, FAR))
        // The default full_check is 10 ticks: the player is gone, but the level stays until the next look.
        binder.think(2)
        binder.think(10)
        assertEquals(mapOf(Lod.FULL to 1), binder.lodCounts())
        binder.think(11)
        assertEquals(mapOf(Lod.SLEEPING to 1), binder.lodCounts())
    }

    @Test
    @Tag("R-SIM-03")
    fun `a sleeping animal gets its needs and mood once a minute and no decisions`() {
        spawn()
        mock.addPlayer().teleport(Location(world, FAR, 5.0, FAR))
        for (tick in 1L..1_300L) binder.think(tick)
        assertEquals(listOf(Lod.SLEEPING, Lod.SLEEPING), levels)
    }

    @Test
    fun `game speed controls elapsed time without slowing the turn queue`() {
        val body = spawn()
        mock.addPlayer().teleport(body.location)
        var tick = 0L
        for (scale in listOf(0.0, 0.5, 2.0)) {
            clock.timeScale(scale)
            repeat(2) {
                clock.advance()
                binder.think(++tick)
            }
        }
        assertEquals(listOf(0L, 0L, 0L, 1L, 2L, 2L), steps)
        assertEquals(5L, binder.get(body)?.loadedTicks)
    }

    @Test
    @Tag("R-SIM-03")
    fun `a sleeping animal counts the whole gap between its turns`() {
        spawn()
        mock.addPlayer().teleport(Location(world, FAR, 5.0, FAR))
        for (tick in 1L..1_300L) {
            clock.advance()
            binder.think(tick)
        }
        // The first turn is a tick, the second covers the minute the sleeping animal is left alone.
        assertEquals(listOf(1L, 1_200L), steps)
    }

    @Test
    fun `death interrupts the current turn and cancels future work`() {
        val body = spawn()
        mock.addPlayer().teleport(body.location)
        beforeTurn = { binder.forget(body) }
        binder.think(1)
        binder.think(2)
        assertEquals(1, forgotten.size)
        assertEquals(emptyList<Lod>(), levels)
    }

    @Test
    fun `death during catch-up stops the remaining modules`() {
        val body = spawn()
        binder.release(body)
        clock.advance(10)
        beforeTurn = { binder.forget(body) }
        binder.bind(body)
        assertEquals(1, forgotten.size)
        assertEquals(emptyList<Long>(), catchUps)
    }

    @Test
    fun `a failing animal does not starve another animal`() {
        val body = spawn()
        val id = checkNotNull(binder.get(body)).id
        mock.addPlayer().teleport(body.location)
        spawn()
        beforeTurn = { if (it.animal.id == id) error("broken turn") }
        binder.think(1)
        binder.think(2)
        assertEquals(listOf(Lod.FULL, Lod.FULL), levels)
    }

    @Test
    fun `a dead animal is forgotten by the modules and an unloaded one is not`() {
        val body = spawn()
        binder.release(body)
        assertEquals(emptyList<java.util.UUID>(), forgotten)
        binder.bind(body)
        binder.forget(body)
        assertEquals(1, forgotten.size)
        binder.release(body)
        // Nothing is bound any more: there is nobody to forget.
        binder.forget(body)
        assertEquals(1, forgotten.size)
    }

    @Test
    @Tag("R-SIM-05")
    fun `a sleeping checkpoint preserves unsimulated time exactly once`() {
        val body = spawn()
        clock.advance()
        binder.think(1)
        clock.advance(600)
        binder.think(601)
        binder.release(body)
        clock.advance(100)
        binder.bind(body)
        clock.advance()
        binder.think(702)
        assertEquals(702L, steps.sum() + catchUps.sum())
        assertEquals(602L, binder.get(body)?.loadedTicks)
        assertEquals(702L, checkNotNull(binder.get(body)).livedTicks + catchUps.sum())
    }

    @Test
    @Tag("R-SIM-05")
    fun `a load calls the catch-up of the modules with the time it was not loaded, within the limit`() {
        val body = spawn()
        binder.release(body)
        clock.advance(100)
        binder.bind(body)
        assertEquals(listOf(100L), catchUps)

        settings = SimulationSettings(catchUpMax = 50)
        binder.release(body)
        clock.advance(100)
        binder.bind(body)
        assertEquals(listOf(100L, 50L), catchUps)
    }
}
