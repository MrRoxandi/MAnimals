package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.AnimalMaterialized
import dev.roxandi.manimals.api.AnimalSpawnFailed
import dev.roxandi.manimals.api.AnimalSpawnRequest
import dev.roxandi.manimals.api.AnimalSpawned
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.PopulationReason
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.GoalController
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.modules.BuiltinModules
import dev.roxandi.manimals.testkit.FakeModelBackend
import dev.roxandi.manimals.testkit.Fixtures
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Pig
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerResourcePackStatusEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.cos
import kotlin.math.sin

private const val AREAS = 10
private const val CAP = 100
private const val SPACING = 256
private val packId = UUID(17, 1)

@Tag("workload")
class CityLoadTest {
    @Test
    @Tag("MA-S07")
    fun `moving crowds overload and recover`() =
        mockWorkload { server, world ->
            City(server, world).exercise()
        }
}

private class City(
    private val server: ServerMock,
    private val world: FarmWorld,
) : Listener {
    private val plugin = MockBukkit.createMockPlugin("MAnimals")
    private val folder = plugin.dataFolder
    private val failure = AtomicReference<String>()
    private val core =
        MAnimalsCore(plugin, random = SeededRandom(17), goals = GoalController { _, _ -> }) { line ->
            if (listOf(
                    "failed",
                    "cannot prepare",
                    "unavailable",
                    "RejectedExecution",
                ).any(line::contains)
            ) {
                failure.compareAndSet(null, line)
            }
        }
    private val director = core.populations()
    private val binder = core.animals() as AnimalBinder
    private val fake = FakeModelBackend()
    private val players = List(AREAS * 2) { server.addPlayer("observer$it") }
    private val birds get() = world.entities.filterIsInstance<Pig>()
    private val trackers get() = birds.count { fake.modelOn(it) != null }
    private var requested = 0
    private var failed = 0
    private var spawned = 0
    private var pushes = 0
    private var materialized = 0

    @EventHandler
    fun ready(event: AnimalMaterialized) {
        materialized++
    }

    @EventHandler
    fun vetoFirst(event: AnimalSpawnRequest) {
        if (++requested == 1) event.isCancelled = true
    }

    @EventHandler
    fun rejected(event: AnimalSpawnFailed) {
        failed++
    }

    @EventHandler
    fun admitted(event: AnimalSpawned) {
        spawned++
    }

    fun exercise() {
        configure()
        moveObservers(0)
        checkNotNull(MockBukkit.getMock()).scheduler.performTicks(WARMUP_TICKS.toLong())
        val baseline = Window("emptyCity").run { if (it % 6 == 0) moveObservers(it / 6 + 1) }
        server.pluginManager.registerEvents(this, plugin)
        core.timings.enabled = true
        core.onLoad(BuiltinModules.modules(core, folder.toPath()))
        core.onEnable()
        try {
            core.models =
                object : ModelBackend by fake {
                    override fun hasModel(model: NamespacedId) = model.path.startsWith("pigeon_")

                    override fun spawnTracker(
                        entity: Entity,
                        model: NamespacedId,
                    ): ModelTracker? = fake.spawnTracker(entity, NamespacedId.of("test_bird"))
                }
            players.forEach { PlayerResourcePackStatusEvent(it, packId, Status.SUCCESSFULLY_LOADED).callEvent() }
            moveObservers(0)
            val saved = seedIndex()
            val start = timer.nanos()
            var first = 0
            Window("cold", core, WARMUP_TICKS).run { tick ->
                if (first == 0 && spawned > 0) {
                    first = tick
                    println("LOAD cold firstSpawnTicks=$first ns=${timer.nanos() - start} fakeTrackers=$trackers")
                }
                check(spawned <= CAP)
            }
            check(requested == 101 && spawned == CAP && failed == 1) {
                "$requested/$spawned/$failed ${failure.get()} ${director.list().map { it.reason }}"
            }
            println("LOAD cold requests=$requested spawned=$spawned veto=1 failed=$failed")
            verify("cold")
            check(director.list().all { it.observers == 2 && it.active > 0 })
            check(director.preview("district0") == PopulationReason.WORLD_FULL)
            val index = checkNotNull(core.ownerIndex())
            val residents = birds
            val city =
                Window("city", core).run { tick ->
                    if (tick % 6 == 0) moveObservers(tick / 6 + 1)
                    if (tick % 20 == 0) index.position(saved[tick].copy(z = tick.toDouble()))
                    integrate(residents)
                }
            check(city.delta > 0 && pushes > 0) { "searches=${city.delta} pushes=$pushes ${failure.get()}" }
            println("LOAD city meanDeltaMs=${city.mockMean - baseline.mockMean}")
            verify("city")
            overload(residents)
            wake()
            square()
            check(players.sumOf { index.of(it.uniqueId).size } == 900)
        } finally {
            core.onDisable()
        }
        val message = failure.get()
        check(message == null) { message }
    }

    private fun seedIndex(): List<OwnedAnimal> {
        val index = checkNotNull(core.ownerIndex())
        val records =
            List(900) { i ->
                val owner = players[i % players.size]
                OwnedAnimal(
                    UUID(17, i.toLong()),
                    owner.uniqueId,
                    NamespacedId.of("cat"),
                    null,
                    world.uid,
                    owner.location.x,
                    100.0,
                    0.0,
                    1,
                )
            }
        records.forEach(index::put)
        val saved = players.flatMap { index.of(it.uniqueId) }
        check(saved.map { it.id }.toSet() == records.map { it.id }.toSet())
        println("LOAD city indexed=${saved.size} observers=${players.size} areas=${director.list().size}")
        return saved
    }

    private fun verify(label: String) {
        val views = director.list()
        val worldView = views.first()
        val active = views.sumOf { it.active }
        val occupied = worldView.worldOccupied
        println(
            "LOAD $label active=$active dormant=${views.sumOf { it.dormant }} " +
                "occupied=$occupied reserved=${views.sumOf { it.reserved }} " +
                "modelSlots=${worldView.worldModels} trackers=$trackers bodies=${birds.size} pushes=$pushes",
        )
        check(views.size == AREAS)
        check(views.all { it.worldMaximum == CAP && it.worldOccupied == CAP && it.reserved == 0 })
        check(active == CAP && worldView.worldModels == CAP && trackers == CAP && birds.size == CAP)
        check(binder.lodCounts().values.sum() == CAP)
        check(director.metrics().pending == 0)
        fake.journal.clear()
    }

    private fun moveObservers(turn: Int) {
        players.forEachIndexed { index, player ->
            val district = (turn + index / 2) % AREAS
            val side = if (index % 2 == 0) -1 else 1
            check(player.teleport(Location(world, district * SPACING + 10.0 + side * 24, 100.0, 8.0 + turn % 5)))
        }
    }

    private fun integrate(residents: List<Pig>) {
        for (bird in residents) {
            val impulse = bird.velocity
            if (impulse.lengthSquared() == 0.0) continue
            val next = bird.location.add(impulse)
            if (next.isChunkLoaded) {
                check(bird.teleport(next))
                pushes++
            }
        }
    }

    private fun overload(residents: List<Pig>) {
        settings("simulation: {lod: {simple_every: 1t}, budget: {max_animals: 1, max_skip: 2}}")
        val retired = residents.first()
        binder.forget(retired)
        retired.remove()
        val returning = residents.last()
        binder.release(returning)
        binder.bind(returning)
        val start = director.metrics()
        val moving = residents.drop(1).dropLast(1)
        var bursts = 0
        val stress =
            Window("overload", core, 120).run { tick ->
                integrate(moving)
                if (tick > 0) {
                    check(director.metrics().degraded)
                    if (binder.lastServed > 1) bursts++
                }
            }
        val end = director.metrics()
        check(end.degraded)
        check(stress.deferrals > 0 && stress.delta > 0)
        check(bursts > 0 && end.skipped > start.skipped && end.admitted == start.admitted)
        check(end.pending == 1 && director.list().sumOf { it.active } == 98)
        settings("")
        Window("recovery", core, WARMUP_TICKS).run()
        check(director.metrics().admitted == end.admitted + 1)
        verify("recovery")
    }

    private fun wake() {
        val residents = birds.associateWith { checkNotNull(binder.get(it)).id }
        residents.keys.forEach(binder::release)
        val views = director.list()
        check(views.sumOf { it.dormant } == CAP && views.first().worldOccupied == CAP && trackers == 0)
        println(
            "LOAD unload active=${views.sumOf { it.active }} dormant=${views.sumOf { it.dormant }} " +
                "occupied=${views.first().worldOccupied} modelSlots=${views.first().worldModels} trackers=$trackers",
        )
        val before = materialized
        val start = timer.nanos()
        residents.keys.forEach(binder::bind)
        check(director.metrics().pending == CAP)
        val latency = LongArray(CAP)
        val nanos = LongArray(CAP)
        var restored = 0
        Window("wake", core, WARMUP_TICKS).run { tick ->
            val active = materialized - before
            check(director.metrics().pending == CAP - active)
            check(active in restored..restored + 1)
            if (active > restored) {
                latency[restored] = tick.toLong()
                nanos[restored++] = timer.nanos() - start
            }
        }
        check(restored == CAP && residents.all { (body, id) -> binder.get(body)?.id == id })
        println("LOAD wake n=$restored ticks=${quantiles(latency)} ns=${quantiles(nanos)} lastTick=${latency.last()}")
        verify("wake")
    }

    private fun square() {
        val residents = birds
        residents.forEachIndexed { index, bird ->
            check(bird.teleport(Location(world, 4.5 + index % 10, 102.0, 4.5 + index / 10)))
        }
        val minutes = System.getProperty("manimals.soakMinutes").toInt()
        require(minutes == 0 || minutes in 30..60)
        val start = timer.nanos()
        var round = 0
        do {
            val moved = pushes
            val scans = core.navigation().flockScans
            val window =
                Window("square$round", core).run { tick ->
                    players.forEachIndexed { index, player ->
                        val angle = tick * 0.03 + index * Math.PI / 10
                        check(player.teleport(Location(world, 9 + 8 * sin(angle), 100.0, 9 + 8 * cos(angle))))
                    }
                    integrate(residents)
                    if (tick % 100 == 99) {
                        residents.forEachIndexed { i, bird ->
                            check(bird.teleport(Location(world, 4.5 + i % 10, 102.0, 4.5 + i / 10)))
                        }
                    }
                }
            check(pushes > moved && core.navigation().flockScans > scans) { failure.get() ?: "No flock movement" }
            check(window.delta > 0 && window.deferrals > 0)
            verify("square${round++}")
        } while (timer.nanos() - start < TimeUnit.MINUTES.toNanos(minutes.toLong()))
        residents.forEach(binder::release)
        Window("drain", core, 100).run()
        check(core.navigation().pending == 0 && trackers == 0)
    }

    private fun settings(extra: String) {
        folder.resolve("config.yml").writeText("model_readiness: { pack_id: '$packId' }\n$extra")
        if (core.revision > 0) {
            val report = core.reload()
            check(!report.failed) { report.diagnostics }
        }
    }

    private fun configure() {
        folder.mkdirs()
        settings("")
        folder.resolve("profiles").mkdirs()
        folder.resolve("profiles/ambient.yml").writeText(Fixtures.all().getValue("optional/profiles/ambient.yml"))
        folder.resolve("behaviors").mkdirs()
        folder.resolve("behaviors/dove.yml").writeText(
            """
            id: dove
            abstract: true
            regions:
              activity:
                initial: fly
                states:
                  fly:
                    on_enter:
                      - signal{name=depart} @flock{r=12}
                    goal: wander{r=4}
                    after: 3s -> ^pause
                  pause:
                    goal: stop
                    after: 1t -> ^fly
            """.trimIndent(),
        )
        folder.resolve("populations").mkdirs()
        repeat(AREAS) { district ->
            val offset = district * SPACING
            for (cx in -1..1) for (cz in -1..1) world.loadChunk(offset / 16 + cx, cz)
            val anchors =
                List(20) { i ->
                    val x = offset + 6 + i % 5 * 2
                    val z = 6 + i / 5 * 2
                    world.getBlockAt(x, 99, z).type = Material.STONE
                    "p$i: {x: $x, y: 100, z: $z}"
                }
            folder.resolve("populations/district$district.yml").writeText(
                """
                profile: ambient
                species: manimals:pigeon
                breeds: {rock: 1}
                habitat:
                  world: ${world.name}
                  surfaces: [STONE]
                  anchors: {${anchors.joinToString()}}
                population:
                  target-per-area: 100
                  max-per-area: 100
                  max-per-world: 100
                  max-models-per-world: 100
                  group-size: 3..6
                  activation-radius: 48
                  deactivation-radius: 80
                  respawn-delay: 2t
                """.trimIndent(),
            )
        }
    }
}
