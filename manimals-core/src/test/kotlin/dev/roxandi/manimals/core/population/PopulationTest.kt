package dev.roxandi.manimals.core.population

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent
import dev.roxandi.manimals.api.AnimalMaterialized
import dev.roxandi.manimals.api.AnimalSpawnRequest
import dev.roxandi.manimals.api.AnimalSpawned
import dev.roxandi.manimals.api.PopulationReason
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.SpawnerFixture
import dev.roxandi.manimals.core.content.exportSchemas
import dev.roxandi.manimals.testkit.FakeModelBackend
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Horse
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.UUID
import kotlin.io.path.createParentDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.readText
import kotlin.io.path.writeText

abstract class PopulationFixture : SpawnerFixture() {
    protected val service get() = core.populations()
    protected val world get() = location.world
    protected val file get() = root.resolve("populations/plaza.yml").createParentDirectories()
    protected val yaml get() =
        """
        profile: ambient
        species: manimals:horse
        breeds: {arab: 3}
        habitat:
          world: ${world.name}
          anchors:
            fountain: {x: 24, y: 5, z: 8, weight: 2}
            arch: {x: 28, y: 5, z: 8}
          surfaces: [STONE]
          conditions: [day, '!rain']
        population:
          target-per-area: 2
          max-per-area: 2
          max-per-world: 2
          group-size: 1..2
          activation-radius: 48
          deactivation-radius: 80
          respawn-delay: 2t
        """.trimIndent()

    protected fun configure(
        text: String = yaml,
        capabilities: String = "{}",
    ) {
        val profile = root.resolve("profiles/ambient.yml").createParentDirectories()
        profile.writeText("lifecycle: ephemeral\ncapabilities: $capabilities")
        file.writeText(text)
        val report = core.reload()
        assertFalse(report.failed, report.diagnostics.toString())
        world.time = 1000
    }

    protected fun floor() {
        world.loadChunk(1, 0)
        for (x in 22..30) for (z in 6..10) world.getBlockAt(x, 4, z).type = Material.STONE
    }
}

class PopulationTest : PopulationFixture() {
    @Test
    fun `population schema and atomic validation`() {
        configure()
        exportSchemas(root, core.schemas)
        assertTrue(root.resolve(".schema/populations.json").readText().contains("target-per-area"))
        val revision = core.revision
        for ((key, replacement) in mapOf(
            "ambient" to "legacy",
            "horse" to "absent",
            "arab" to "missing",
            "2t" to "0t",
            "weight: 2" to "weight: 0",
            "1..2" to "2..1",
            "48" to "81",
            "STONE" to "LAVA",
            "day" to "cold",
            "target-per-area: 2" to "target-per-area: 3",
            "x: 24" to "x: abc",
        )) {
            file.writeText(yaml.replace(key, replacement))
            val report = core.reload()
            assertTrue(report.failed, key)
            assertEquals(revision, core.revision)
        }
    }

    @Test
    @Tag("MA-S06")
    fun `two observers and overlapping requests share one budget across areas`() {
        configure()
        floor()
        mock.addPlayer().teleport(location)
        mock.addPlayer().teleport(location.clone().add(50.0, 0.0, 0.0))
        assertEquals(PopulationReason.READY, service.preview("plaza"))
        assertEquals(0, core.trackedAnimals())
        val requests = List(100) { service.spawnPopulation("plaza").toCompletableFuture() }
        core.runServerTick()
        assertEquals(1, core.trackedAnimals())
        assertEquals(1, requests.count { it.getNow(null)?.id != null })
        assertTrue(requests.all { it.isDone })
        repeat(20) { core.runServerTick() }
        assertEquals(2, service.inspect("plaza")?.active)
        assertEquals(2, service.inspect("plaza")?.observers)
        val id = requests.first().join().id!!
        assertEquals("arab", core.animals().loaded(id)?.breed)
        assertNotNull(service.anchor(id))
        assertEquals(PopulationReason.AREA_FULL, service.preview("plaza"))
        file.resolveSibling("park.yml").writeText(yaml)
        assertFalse(core.reload().failed)
        assertEquals(PopulationReason.WORLD_FULL, service.preview("park"))
        assertEquals(2, service.list().size)
        assertEquals(2, core.trackedAnimals())
    }

    @Test
    fun `world slots survive unload and restore once across a hundred binding cycles`() {
        configure(yaml.replace("1..2", "2..2"))
        floor()
        mock.addPlayer().teleport(location)
        repeat(10) { core.runServerTick() }
        val binder = core.animals() as AnimalBinder
        val bodies = world.entities.filterIsInstance<Horse>()
        assertEquals(2, bodies.size)
        val ids = bodies.map { checkNotNull(binder.get(it)).id }
        assertEquals(ids.toSet(), service.flock(ids.first()).toSet())
        repeat(100) {
            bodies.forEach(binder::release)
            assertEquals(0, core.trackedAnimals())
            assertEquals(2, service.inspect("plaza")?.dormant)
            assertTrue(service.flock(ids.last()).isEmpty())
            core.runServerTick()
            assertEquals(PopulationReason.AREA_FULL, service.preview("plaza"))
            bodies.forEach(binder::bind)
            assertEquals(0, service.inspect("plaza")?.active)
            core.runServerTick()
            assertEquals(1, service.inspect("plaza")?.active)
            repeat(4) { core.runServerTick() }
            assertEquals(2, service.inspect("plaza")?.active)
            assertEquals(ids.toSet(), service.flock(ids.last()).toSet())
        }
        val restored = PopulationSlots(mock, binder) {}
        repeat(2) { restored.restore(world) }
        assertEquals(ids.toSet(), restored.all.keys)
        assertEquals(2, restored.occupied(world.name))
        assertTrue(core.profiles().change(checkNotNull(binder.loaded(ids.first())), "legacy"))
        assertNull(service.anchor(ids.first()))
        assertEquals(listOf(ids.last()), service.flock(ids.last()))
        assertEquals(1, service.inspect("plaza")?.active)
        assertEquals(PopulationReason.COOLDOWN, service.preview("plaza"))
        binder.forget(bodies.last())
        assertEquals(0, service.inspect("plaza")?.worldOccupied)
        assertTrue(world.persistentDataContainer.keys.none { it.key.startsWith("population/") })
    }

    private fun residents(): List<Horse> {
        configure(yaml.replace("1..2", "2..2"))
        floor()
        mock.addPlayer().teleport(location)
        repeat(10) { core.runServerTick() }
        return world.entities.filterIsInstance<Horse>().also { assertEquals(2, it.size) }
    }

    private fun budget(count: Int) {
        root.resolve("config.yml").writeText("simulation: {budget: {max_animals: $count}}")
        assertFalse(core.reload().failed)
    }

    @Test
    fun `returning residents wait before materialization even on lookup and reload while legacy binds immediately`() {
        val bodies = residents()
        val binder = core.animals() as AnimalBinder
        val permanent = spawn()
        val legacy = checkNotNull(binder.bodyOf(permanent))
        val events = mutableListOf<UUID>()
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun bound(event: AnimalMaterialized) {
                    events.add(event.id)
                }
            },
            plugin,
        )
        (bodies + legacy).forEach(binder::release)
        budget(0)
        repeat(2) {
            bodies.forEach { body ->
                EntityAddToWorldEvent(body, world).callEvent()
                binder.get(body)
            }
        }
        binder.bind(legacy)
        budget(0)
        repeat(4) { core.runServerTick() }
        assertEquals(listOf(permanent.id), events)
        assertEquals(2, service.metrics().pending)
        assertEquals(2, service.inspect("plaza")?.dormant)
        assertTrue(bodies.all { it.isValid })
        budget(64)
        assertEquals(0, service.inspect("plaza")?.active)
        core.runServerTick()
        assertEquals(1, service.inspect("plaza")?.active)
        repeat(8) { core.runServerTick() }
        assertEquals(3, events.distinct().size)
        assertEquals(2, service.inspect("plaza")?.active)
        assertEquals(0, service.metrics().pending)
    }

    @Test
    fun `a legacy turn consuming the last simulation slot holds the returning batch`() {
        val bodies = residents()
        val binder = core.animals() as AnimalBinder
        bodies.forEach(binder::release)
        budget(1)
        spawn()
        bodies.forEach(binder::bind)
        core.runServerTick()
        assertEquals(1, binder.lastServed)
        assertTrue(service.metrics().degraded)
        assertEquals(2, service.metrics().pending)
        assertEquals(0, service.inspect("plaza")?.active)
        budget(64)
        core.runServerTick()
        assertEquals(1, service.inspect("plaza")?.active)
    }

    @Test
    fun `old slots reserve conservatively until the returning body proves its species`() {
        val bodies = residents()
        val pdc = world.persistentDataContainer
        val key = NamespacedKey("manimals", "population/${checkNotNull(core.animals().get(bodies.first())).id}")
        val value = checkNotNull(pdc.get(key, PersistentDataType.STRING))
        pdc.set(key, PersistentDataType.STRING, value.lines().take(6).joinToString("\n"))
        core.onDisable()
        cores.remove(core)
        core = MAnimalsCore(plugin, root, goals = { _, _ -> }) { logs += it }.also { cores += it }
        core.onLoad(emptyList())
        core.onEnable()
        assertEquals(1, service.inspect("plaza")?.worldModels)
        repeat(5) { core.runServerTick() }
        assertEquals(0, service.inspect("plaza")?.worldModels)
        assertEquals("manimals:horse", pdc.get(key, PersistentDataType.STRING)?.substringAfterLast('\n'))
    }

    @Test
    fun `restoring a missing profile after a cold bind cannot skip the thaw budget`() {
        val bodies = residents()
        val binder = core.animals() as AnimalBinder
        bodies.forEach(binder::release)
        file.deleteExisting()
        root.resolve("profiles/ambient.yml").deleteExisting()
        budget(0)
        bodies.forEach(binder::bind)
        configure()
        repeat(3) { core.runServerTick() }
        assertEquals(0, service.inspect("plaza")?.active)
        assertEquals(2, service.metrics().pending)
        budget(1)
        core.runServerTick()
        assertEquals(1, service.inspect("plaza")?.active)
        assertEquals(0, binder.lastServed)
        assertEquals(0, service.metrics().backlog)
        core.runServerTick()
        assertEquals(1, binder.lastServed)
        assertEquals(1, service.metrics().pending)
    }

    @Test
    fun `interacting during a queued restore protects the resident after the player leaves`() {
        configure(yaml.replace("target-per-area: 2", "target-per-area: 1"))
        floor()
        val player = mock.addPlayer()
        player.teleport(location)
        core.runServerTick()
        val body = world.entities.filterIsInstance<Horse>().single()
        val binder = core.animals() as AnimalBinder
        val id = checkNotNull(binder.get(body)).id
        binder.release(body)
        budget(0)
        binder.bind(body)
        player.teleport(body.location)
        PlayerInteractEntityEvent(player, body).callEvent()
        repeat(3) {
            assertEquals(id, binder.get(body)?.id)
            binder.bind(body)
            core.runServerTick()
        }
        assertEquals(1, service.metrics().pending)
        player.teleport(location.clone().add(200.0, 0.0, 0.0))
        budget(1)
        core.runServerTick()
        assertEquals(id, binder.loaded(id)?.id)
        core.runServerTick()
        assertEquals(1, service.metrics().pending)
        mock.scheduler.performTicks(1)
        mock.scheduler.waitAsyncTasksFinished()
        mock.scheduler.performTicks(2)
        assertEquals(0, service.metrics().pending)
        assertTrue(body.isValid)
        assertEquals(id, binder.loaded(id)?.id)
        assertEquals(1, service.inspect("plaza")?.active)
    }

    @Test
    fun `startup and thaw share the wake budget even with the area removed`() {
        val bodies = residents()
        core.onDisable()
        cores.remove(core)
        file.deleteExisting()
        root.resolve("config.yml").writeText("simulation: {budget: {max_animals: 0}}")
        core = MAnimalsCore(plugin, root, goals = { _, _ -> }) { logs += it }.also { cores += it }
        core.onLoad(emptyList())
        core.onEnable()
        assertEquals(0, core.trackedAnimals())
        assertEquals(2, service.metrics().pending)
        budget(64)
        core.runServerTick()
        assertEquals(1, core.trackedAnimals())
        repeat(6) { core.runServerTick() }
        assertEquals(2, core.trackedAnimals())
        val species = root.resolve("species/horse.yml")
        val original = species.readText()
        species.deleteExisting()
        budget(0)
        species.writeText(original)
        budget(0)
        assertEquals(2, service.metrics().pending)
        assertTrue(bodies.all { it.isValid })
        budget(64)
        core.runServerTick()
        assertEquals(1, service.metrics().pending)
        repeat(5) { core.runServerTick() }
        assertEquals(0, service.metrics().pending)
    }

    @Test
    fun `remove and death invalidate pending restores before the next admission turn`() {
        val bodies = residents()
        val binder = core.animals() as AnimalBinder
        bodies.forEach(binder::release)
        bodies.forEach(binder::bind)
        assertEquals(2, service.metrics().pending)
        EntityRemoveFromWorldEvent(bodies.first(), world).callEvent()
        val source = DamageSource.builder(DamageType.GENERIC).build()
        EntityDeathEvent(bodies.last(), source, mutableListOf(), 0).callEvent()
        assertEquals(0, service.metrics().pending)
        assertEquals(1, service.inspect("plaza")?.dormant)
        repeat(6) { core.runServerTick() }
        assertEquals(0, core.trackedAnimals())
    }

    @Test
    fun `forgetting an unbound resident cancels its pending restore`() {
        val body = residents().first()
        val binder = core.animals() as AnimalBinder
        binder.release(body)
        binder.bind(body)
        assertEquals(1, service.metrics().pending)
        binder.forget(body)
        assertEquals(0, service.metrics().pending)
        core.runServerTick()
        assertNull(binder.get(body))
        assertEquals(1, service.inspect("plaza")?.worldOccupied)
    }

    @Test
    fun `wake and new placement share one turn even when a request is already waiting`() {
        configure()
        floor()
        mock.addPlayer().teleport(location)
        core.runServerTick()
        val body = world.entities.filterIsInstance<Horse>().single()
        val binder = core.animals() as AnimalBinder
        binder.release(body)
        binder.bind(body)
        val request = service.spawnPopulation("plaza").toCompletableFuture()
        core.runServerTick()
        assertEquals(1, core.trackedAnimals())
        assertFalse(request.isDone)
        repeat(6) { core.runServerTick() }
        assertTrue(request.isDone)
        assertEquals(2, core.trackedAnimals())
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "variants: { tabby: { model: tabby_model } }",
            "skins: { available: { calico: { stages: { adult: { model: calico_model } } } } }",
            "breeds: { arab: { model: { stages: { adult: { model: breed_model } } } } }",
            "breeds: { arab: { variants: { red: { model: red_model } } } }",
        ],
    )
    fun `market colors and skin names reserve no model until an override references one`(override: String) {
        val source = root.resolve("species/horse.yml")
        val base = "body: { type: HORSE, movement: ground }\n"
        source.writeText(
            base + "variants: { tabby: { weight: 3 } }\n" +
                "skins: { available: { calico: { name: collection.calico } } }\n" +
                "breeds: { arab: { variants: { red: { weight: 1 } }, model: { stages: { adult: { scale: 1.1 } } } } }",
        )
        configure("$yaml\n  max-models-per-world: 0")
        floor()
        mock.addPlayer().teleport(location)
        assertEquals(PopulationReason.READY, service.preview("plaza"))
        core.runServerTick()
        assertEquals(1, service.inspect("plaza")?.active)
        assertEquals(0, service.inspect("plaza")?.worldModels)
        source.writeText(base + (if (override.startsWith("breeds")) "" else "breeds: { arab: {} }\n") + override)
        assertFalse(core.reload().failed)
        assertEquals(1, service.inspect("plaza")?.worldModels)
        assertEquals(PopulationReason.MODEL_LIMIT, service.preview("plaza"))
    }

    @Test
    fun `a dormant native slot reserves its new model on reload`() {
        configure("$yaml\n  max-models-per-world: 1")
        floor()
        mock.addPlayer().teleport(location)
        core.runServerTick()
        val body = world.entities.filterIsInstance<Horse>().single()
        (core.animals() as AnimalBinder).release(body)
        assertEquals(0, service.inspect("plaza")?.worldModels)
        val source = root.resolve("species/horse.yml")
        source.writeText(source.readText() + "\nmodel: { stages: { adult: { model: horse_model } } }")
        assertFalse(core.reload().failed)
        assertEquals(1, service.inspect("plaza")?.worldModels)
        assertEquals(PopulationReason.MODEL_LIMIT, service.preview("plaza"))
    }

    @Test
    fun `resident species hold model slots after removal and reassignment of their area`() {
        val bodies = residents()
        (core.animals() as AnimalBinder).release(bodies.first())
        val source = root.resolve("species/horse.yml")
        val original = source.readText()
        root.resolve("species/pony.yml").writeText(original)
        val modeled = original + "\nmodel: { stages: { adult: { model: horse_model } } }"
        source.writeText(modeled)
        root.resolve("species/mare.yml").writeText(modeled)
        file.deleteExisting()
        val larger = yaml.replace("max-per-world: 2", "max-per-world: 4") + "\n  max-models-per-world: 2"
        file.resolveSibling("park.yml").writeText(larger.replace("horse", "mare"))
        repeat(2) {
            assertFalse(core.reload().failed)
            assertEquals(2, service.inspect("park")?.worldModels)
            assertEquals(PopulationReason.MODEL_LIMIT, service.preview("park"))
            file.writeText(larger.replace("horse", "pony"))
        }
    }

    @Test
    fun `promotion during admission preserves the next singleton group delay`() {
        configure(yaml.replace("1..2", "1..1"))
        floor()
        mock.addPlayer().teleport(location)
        core.runServerTick()
        val first = checkNotNull(core.animals().get(world.entities.filterIsInstance<Horse>().single()))
        var promoted = false
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalSpawnRequest) {
                    if (!promoted) promoted = core.profiles().change(first, "legacy")
                }
            },
            plugin,
        )
        repeat(2) { core.runServerTick() }
        assertTrue(promoted)
        assertEquals(PopulationReason.COOLDOWN, service.preview("plaza"))
        val binder = core.animals() as AnimalBinder
        checkNotNull(binder.bodyOf(first)).teleport(location.clone().add(100.0, 0.0, 0.0))
        repeat(2) { core.runServerTick() }
        val view = checkNotNull(service.inspect("plaza"))
        assertEquals(2, view.active)
        assertEquals(view.evaluatedAt + 2, view.nextAttempt)
        val ids =
            world.entities
                .filterIsInstance<Horse>()
                .mapNotNull { binder.get(it)?.id }
                .filter { it != first.id }
        ids.forEach { assertEquals(listOf(it), service.flock(it)) }
    }
}

class AdmissionTest : PopulationFixture() {
    @Test
    fun `a cancelled creation leaves no resident or persisted reservation`() {
        configure(yaml.replace("target-per-area: 2", "target-per-area: 1"))
        floor()
        mock.addPlayer().teleport(location)
        var cancel = true
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun spawning(event: CreatureSpawnEvent) {
                    if (cancel) event.isCancelled = true
                }
            },
            plugin,
        )
        val request = service.spawnPopulation("plaza").toCompletableFuture()
        core.runServerTick()
        assertEquals(PopulationReason.REJECTED, request.join().reason)
        assertVacant()
        cancel = false
        repeat(4) { core.runServerTick() }
        assertEquals(1, service.inspect("plaza")?.active)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `late observer loss restores the original native animal`(despawn: Boolean) {
        configure("$yaml\nconvert: [NATURAL]", "{behavior: true}")
        floor()
        val observer = mock.addPlayer()
        observer.teleport(location)
        var bound = false
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun materialized(event: AnimalMaterialized) {
                    bound = true
                    observer.teleport(location.clone().add(100.0, 0.0, 0.0))
                }
            },
            plugin,
        )
        val at = location.clone().add(24.5, 0.0, 8.5)
        val native =
            world.spawn(at, Horse::class.java, CreatureSpawnEvent.SpawnReason.NATURAL) {
                it.removeWhenFarAway = despawn
            }
        core.runServerTick()
        assertTrue(bound)
        assertEquals(0, service.metrics().admitted)
        assertEquals(native, mock.getEntity(native.uniqueId))
        assertNull(core.animals().get(native))
        assertTrue(native.persistentDataContainer.keys.isEmpty())
        assertEquals(despawn, native.removeWhenFarAway)
        assertTrue(removedGoals.isEmpty())
        assertVacant()
    }

    @ParameterizedTest
    @ValueSource(strings = ["bind", "confirm", "approve"])
    fun `conversion removes native goals only after approval`(phase: String) {
        configure("$yaml\nconvert: [NATURAL]", "{behavior: true}")
        floor()
        mock.addPlayer().teleport(location)
        val at = location.clone().add(24.5, 0.0, 8.5)
        val native = world.spawn(at, Horse::class.java, CreatureSpawnEvent.SpawnReason.NATURAL) {}
        var goalsAtConfirmation: List<UUID>? = null
        core
            .profiles()
            .restrict { _, action, _ ->
                if (native.persistentDataContainer.keys.isNotEmpty()) {
                    if (action == ProfileAction.VISIBILITY && phase == "bind") error("binding unavailable")
                    if (action == ProfileAction.SPAWN) {
                        goalsAtConfirmation = removedGoals.toList()
                        if (phase == "confirm") error("confirmation unavailable")
                    }
                }
                true
            }.use { core.runServerTick() }
        if (phase == "approve") {
            assertEquals(emptyList<UUID>(), goalsAtConfirmation)
            assertEquals(listOf(native.uniqueId), removedGoals)
            assertEquals(1, service.metrics().admitted)
        } else {
            assertTrue(logs.any { "unavailable" in it })
            assertTrue(native.isValid)
            assertTrue(native.persistentDataContainer.keys.isEmpty())
            assertTrue(removedGoals.isEmpty())
            assertVacant()
        }
    }

    private fun assertVacant() {
        assertEquals(0, core.trackedAnimals())
        assertEquals(0, service.inspect("plaza")?.worldOccupied)
        assertFalse(world.persistentDataContainer.keys.any { it.key.startsWith("population/") })
    }

    @Test
    fun `spawn observers count the committed resident once`() {
        configure()
        floor()
        mock.addPlayer().teleport(location)
        var observed: Pair<Int, Int>? = null
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun spawned(event: AnimalSpawned) {
                    val view = checkNotNull(service.inspect("plaza"))
                    observed = view.worldOccupied to view.reserved
                }
            },
            plugin,
        )
        core.runServerTick()
        assertEquals(1 to 0, observed)
    }
}

class PlacementTest : PopulationFixture() {
    @Test
    fun `throwing final restriction keeps a protected resident counted through reload`() {
        configure(yaml.replace("target-per-area: 2", "target-per-area: 1"))
        floor()
        mock.addPlayer().teleport(location)
        var resident: UUID? = null
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun bound(event: AnimalMaterialized) {
                    resident = event.id
                    checkNotNull(mock.getEntity(event.bodyId)).customName(Component.text("Protected"))
                }
            },
            plugin,
        )
        val request = service.spawnPopulation("plaza").toCompletableFuture()
        core
            .profiles()
            .restrict { _, action, _ ->
                if (resident != null && action == ProfileAction.SPAWN) error("restriction unavailable")
                true
            }.use { core.runServerTick() }
        assertEquals(PopulationReason.UNAVAILABLE, request.join().reason)
        assertEquals(0, service.metrics().admitted)
        val id = checkNotNull(resident)
        assertEquals(1, service.inspect("plaza")?.worldOccupied)
        val restored = PopulationSlots(mock, core.animals() as AnimalBinder) {}
        restored.restore(world)
        assertEquals(setOf(id), restored.all.keys)
        assertFalse(core.reload().failed)
        repeat(5) { core.runServerTick() }
        assertEquals(PopulationReason.AREA_FULL, service.preview("plaza"))
        assertEquals(id, core.animals().get(world.entities.filterIsInstance<Horse>().single())?.id)
    }

    @ParameterizedTest
    @ValueSource(strings = ["moved", "viewer", "spectator", "surface", "denied", "vanished", "promoted"])
    fun `materialization cannot confirm a stale habitat or observer`(change: String) {
        configure()
        floor()
        val observer = mock.addPlayer()
        observer.teleport(location)
        var success = false
        var allowed = true
        core.profiles().restrict { _, action, _ -> action != ProfileAction.SPAWN || allowed }
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun bound(event: AnimalMaterialized) {
                    val body = checkNotNull(mock.getEntity(event.bodyId))
                    when (change) {
                        "moved" -> {
                            body.teleport(location)
                        }

                        "viewer" -> {
                            observer.teleport(location.clone().add(100.0, 0.0, 0.0))
                        }

                        "spectator" -> {
                            observer.gameMode = org.bukkit.GameMode.SPECTATOR
                        }

                        "surface" -> {
                            body.location
                                .subtract(0.0, 1.0, 0.0)
                                .block.type = Material.AIR
                        }

                        "denied" -> {
                            allowed = false
                        }

                        "vanished" -> {
                            body.remove()
                        }

                        "promoted" -> {
                            check(core.profiles().change(checkNotNull(core.animals().get(body)), "legacy"))
                        }
                    }
                }

                @EventHandler
                fun spawned(event: AnimalSpawned) {
                    success = event.spawn.profile == "ambient"
                }
            },
            plugin,
        )
        val request = service.spawnPopulation("plaza").toCompletableFuture()
        core.runServerTick()
        assertEquals(PopulationReason.REJECTED, request.join().reason)
        assertFalse(success)
        assertEquals(0, service.metrics().admitted)
        if (change == "vanished") assertEquals(1, service.inspect("plaza")?.worldOccupied)
        if (change == "promoted") {
            assertEquals(0, service.inspect("plaza")?.worldOccupied)
            assertEquals(
                "legacy",
                core
                    .animals()
                    .get(world.entities.filterIsInstance<Horse>().single())
                    ?.profile
                    ?.id,
            )
        }
    }

    @Test
    fun `zero wakeups and invalid limits cannot accidentally create an animal`() {
        root.resolve("config.yml").writeText("simulation: {budget: {max_animals: 0}}")
        configure()
        floor()
        mock.addPlayer().teleport(location)
        repeat(5) { core.runServerTick() }
        assertEquals(PopulationReason.OVER_BUDGET, service.preview("plaza"))
        assertEquals(0, core.trackedAnimals())
        file.writeText(yaml.replace("48", Int.MAX_VALUE.toString()))
        assertTrue(core.validate().failed)
        file.writeText(yaml.replace("conditions:", "biomes: [bad:id:invalid]\n  conditions:"))
        assertTrue(core.validate().failed)
        file.writeText("$yaml\nconvert: [NATURAL]")
        file.resolveSibling("duplicate.yml").writeText(file.readText())
        assertTrue(core.validate().failed)
    }

    @Test
    fun `a reservation made while SQL is pending protects the same body through promotion`() {
        configure(yaml.replace("target-per-area: 2", "target-per-area: 1"))
        floor()
        val player = mock.addPlayer()
        player.teleport(location)
        val pending = service.spawnPopulation("plaza").toCompletableFuture()
        core.runServerTick()
        val id = checkNotNull(pending.join().id)
        val body = world.entities.filterIsInstance<Horse>().single()
        player.teleport(location.clone().add(200.0, 0.0, 0.0))
        core.runServerTick()
        mock.scheduler.performTicks(1)
        mock.scheduler.waitAsyncTasksFinished()
        core.isStoring = { it == id }
        mock.scheduler.performTicks(2)
        assertEquals(id, core.animals().get(body)?.id)
        assertEquals(1, service.inspect("plaza")?.active)
        core.isStoring = { false }
        assertTrue(core.profiles().change(checkNotNull(core.animals().loaded(id)), "legacy"))
        repeat(5) { core.runServerTick() }
        assertEquals(0, service.inspect("plaza")?.worldOccupied)
        assertTrue(body.isValid)
        assertEquals(id, core.animals().get(body)?.id)
    }

    @Test
    fun `a returning observer saves the only candidate during the ownership check`() {
        configure(yaml.replace("target-per-area: 2", "target-per-area: 1"))
        floor()
        val player = mock.addPlayer()
        player.teleport(location)
        val pending = service.spawnPopulation("plaza").toCompletableFuture()
        core.runServerTick()
        val id = checkNotNull(pending.join().id)
        player.teleport(location.clone().add(200.0, 0.0, 0.0))
        core.runServerTick()
        mock.scheduler.performTicks(1)
        mock.scheduler.waitAsyncTasksFinished()
        assertEquals(1, service.metrics().pending)
        player.teleport(location)
        mock.scheduler.performTicks(2)
        assertNotNull(core.animals().loaded(id))
        assertEquals(0, service.metrics().pending)
    }

    @Test
    fun `stale or cancelled conversions and marked bodies cannot cause a second placement`() {
        configure("$yaml\nconvert: [NATURAL]")
        floor()
        mock.addPlayer().teleport(location)
        val at = location.clone().add(24.5, 0.0, 8.5)
        val native = world.spawn(at, Horse::class.java, CreatureSpawnEvent.SpawnReason.CUSTOM) {}
        val event = CreatureSpawnEvent(native, CreatureSpawnEvent.SpawnReason.NATURAL)
        event.callEvent()
        event.isCancelled = true
        core.runServerTick()
        assertNull(core.animals().get(native))
        val permanent = spawn()
        val body = checkNotNull((core.animals() as AnimalBinder).bodyOf(permanent))
        body.teleport(at)
        CreatureSpawnEvent(body, CreatureSpawnEvent.SpawnReason.NATURAL).callEvent()
        core.runServerTick()
        assertEquals(permanent.id, core.animals().get(body)?.id)
        assertEquals(0, service.inspect("plaza")?.active)
        val stale = service.spawnPopulation("plaza").toCompletableFuture()
        configure()
        assertEquals(PopulationReason.UNAVAILABLE, stale.join().reason)
        assertEquals(0, service.metrics().pending)
        assertEquals(PopulationReason.UNKNOWN_AREA, service.preview("removed"))
    }

    @Test
    fun `budget pressure rejects pending admissions without disabling service to existing animals`() {
        root.resolve("config.yml").writeText("simulation: {budget: {max_animals: 0, max_skip: 1}}")
        configure()
        floor()
        mock.addPlayer().teleport(location)
        val permanent = spawn()
        val attempt = service.spawnPopulation("plaza").toCompletableFuture()
        core.runServerTick()
        assertEquals(PopulationReason.OVER_BUDGET, attempt.join().reason)
        assertTrue(service.metrics().degraded)
        assertEquals(1, service.metrics().backlog)
        core.runServerTick()
        assertEquals(1, core.lodStatus().served)
        assertEquals(1, core.trackedAnimals())
        assertNotNull(core.animals().loaded(permanent.id))
        assertEquals(2, service.metrics().skipped)
    }

    @Test
    fun `actual eligible viewer, model and final result are needed to consume a carrier slot`() {
        val pack = UUID(1, 2)
        root.resolve("config.yml").writeText("model_readiness: { pack_id: '$pack' }")
        val bird = yaml.replace("horse", "drake").replace("breeds: {arab: 3}", "")
        val species = root.resolve("species/drake.yml")
        val body = species.readText()
        species.writeText("$body\nmodel: { stages: { adult: { model: absent } } }")
        configure(bird)
        core.models = FakeModelBackend()
        floor()
        val far = mock.addPlayer()
        val near = mock.addPlayer()
        far.teleport(location.clone().add(100.0, 0.0, 0.0))
        near.teleport(location)
        PlayerResourcePackStatusEvent(far, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        assertEquals(PopulationReason.MISSING_MODEL, service.preview("plaza"))
        species.writeText("$body\nmodel: { stages: { adult: { model: test_bird } } }")
        configure("$bird\n  max-models-per-world: 1")
        assertEquals(PopulationReason.VIEWER_UNCONFIRMED, service.preview("plaza"))
        PlayerResourcePackStatusEvent(near, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        val config = root.resolve("config.yml")
        val original = config.readText()
        config.writeText("$original\nsimulation: {lod: {full_radius: 10, simple_radius: 16}}")
        assertFalse(core.reload().failed)
        assertEquals(PopulationReason.NO_VIEWER, service.preview("plaza"))
        config.writeText(original)
        assertFalse(core.reload().failed)
        var veto = true
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalSpawnRequest) {
                    if (veto) event.isCancelled = true
                }
            },
            plugin,
        )
        val request = service.spawnPopulation("plaza").toCompletableFuture()
        core.runServerTick()
        assertEquals(PopulationReason.REJECTED, request.join().reason)
        assertEquals(0, service.inspect("plaza")?.worldOccupied)
        veto = false
        repeat(4) { core.runServerTick() }
        assertEquals(1, core.trackedAnimals())
        assertEquals(PopulationReason.MODEL_LIMIT, service.preview("plaza"))
        assertEquals(1, service.inspect("plaza")?.worldModels)
    }

    @Test
    fun `a deferred request never creates an extra group on top of automatic admission`() {
        configure()
        floor()
        mock.addPlayer().teleport(location)
        val pending = service.spawnPopulation("plaza").toCompletableFuture()
        pending.thenRun { service.spawnPopulation("plaza") }
        core.runServerTick()
        assertEquals(1, service.metrics().pending)
        assertEquals(1, service.metrics().admitted)
        core.runServerTick()
        assertEquals(0, service.metrics().pending)
        assertTrue(service.metrics().admitted <= 2)
    }

    @Test
    @Tag("MA-S07")
    fun `a hundred loaded crossings retain one quota and limit retirement work`() {
        configure()
        floor()
        val player = mock.addPlayer()
        player.teleport(location)
        repeat(8) { core.runServerTick() }
        val far = location.clone().add(200.0, 0.0, 0.0)
        repeat(100) {
            player.teleport(far)
            core.runServerTick()
            assertEquals(0, service.inspect("plaza")?.observers)
            assertTrue(service.metrics().pending <= 1)
            player.teleport(location)
            mock.scheduler.performTicks(2)
            core.runServerTick()
            assertEquals(2, service.inspect("plaza")?.worldOccupied)
        }
        assertEquals(2, service.metrics().admitted)
        assertEquals(2, core.trackedAnimals())
    }

    @Test
    @Tag("MA-S07")
    fun `one hundred crossings do not force load or accumulate pending wakeups`() {
        configure()
        val player = mock.addPlayer()
        repeat(100) {
            player.teleport(location)
            assertEquals(PopulationReason.UNLOADED, service.preview("plaza"))
            core.runServerTick()
            player.teleport(location.clone().add(200.0, 0.0, 0.0))
            core.runServerTick()
        }
        assertFalse(world.isChunkLoaded(1, 0))
        assertEquals(0, core.trackedAnimals())
        assertEquals(0, service.metrics().pending)
        assertEquals(PopulationReason.NO_VIEWER, service.preview("plaza"))
    }

    @Test
    fun `checks after request cannot force load a chunk or admit stale observers`() {
        configure()
        floor()
        val player = mock.addPlayer()
        player.teleport(location)
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalSpawnRequest) {
                    if (event.spawn.profile == "ambient") world.unloadChunk(1, 0)
                }
            },
            plugin,
        )
        val result = service.spawnPopulation("plaza").toCompletableFuture()
        core.runServerTick()
        assertNull(result.join().id)
        assertFalse(world.isChunkLoaded(1, 0))
        assertEquals(0, core.trackedAnimals())
    }

    @Test
    fun `weather time surfaces restrictions and model evidence explain an empty area`() {
        configure()
        val player = mock.addPlayer()
        player.teleport(location)
        world.loadChunk(1, 0)
        assertEquals(PopulationReason.UNSAFE, service.preview("plaza"))
        floor()
        world.setStorm(true)
        assertEquals(PopulationReason.CONDITIONS, service.preview("plaza"))
        world.setStorm(false)
        world.time = 18000
        assertEquals(PopulationReason.CONDITIONS, service.preview("plaza"))
        world.time = 1000
        core.profiles().restrict { _, action, _ -> action != ProfileAction.ENTER }.use {
            assertEquals(PopulationReason.DENIED, service.preview("plaza"))
        }
        configure(yaml.replace("horse", "drake").replace("breeds: {arab: 3}", ""))
        assertEquals(PopulationReason.BACKEND_UNAVAILABLE, service.preview("plaza"))
        assertEquals(0, core.trackedAnimals())
    }

    @Test
    fun `retirement checks viewer again after SQL and leaves permanent and named bodies alone`() {
        configure()
        floor()
        val player = mock.addPlayer()
        player.teleport(location)
        val permanent = spawn()
        repeat(10) { core.runServerTick() }
        val horses = world.entities.filterIsInstance<Horse>()
        val animals =
            horses.filter {
                core
                    .animals()
                    .get(it)
                    ?.profile
                    ?.id == "ambient"
            }
        assertEquals(2, animals.size)
        animals.first().customName(Component.text("protected"))

        fun awaitRetirement() {
            runBlocking {
                withTimeout(5_000) {
                    while (service.metrics().pending > 0) {
                        delay(1)
                        mock.scheduler.performOneTick()
                    }
                }
            }
        }
        player.teleport(location.clone().add(200.0, 0.0, 0.0))
        repeat(5) { core.runServerTick() }
        mock.scheduler.performTicks(1)
        assertEquals(1, service.metrics().pending)
        player.teleport(location)
        awaitRetirement()
        assertTrue(animals.all { it.isValid })
        assertEquals(2, service.inspect("plaza")?.active)
        player.teleport(location.clone().add(200.0, 0.0, 0.0))
        repeat(10) {
            core.runServerTick()
            mock.scheduler.performTicks(2)
            mock.scheduler.waitAsyncTasksFinished()
        }
        awaitRetirement()
        assertNotNull(core.animals().loaded(permanent.id))
        assertTrue(animals.first().isValid)
        val view = checkNotNull(service.inspect("plaza"))
        val metrics = service.metrics()
        assertFalse(
            animals.last().isValid,
            "active=${view.active}, pending=${metrics.pending}, retired=${metrics.retired}, last=${view.reason}",
        )
        assertEquals(1, service.inspect("plaza")?.active)
    }

    @Test
    fun `remote vanilla spawns cannot consume a turn for a local conversion or automatic placement`() {
        configure("${yaml.replace("1..2", "2..2")}\nconvert: [NATURAL]")
        floor()
        mock.addPlayer().teleport(location)
        val reason = CreatureSpawnEvent.SpawnReason.NATURAL
        val remote = world.spawn(location.clone().add(100.0, 0.0, 0.0), Horse::class.java, reason) {}
        assertEquals(0, service.metrics().pending)
        val local = world.spawn(location.clone().add(24.5, 0.0, 8.5), Horse::class.java, reason) {}
        core.runServerTick()
        assertNotNull(core.animals().get(local))
        repeat(6) {
            CreatureSpawnEvent(remote, reason).callEvent()
            core.runServerTick()
        }
        assertNull(core.animals().get(remote))
        assertEquals(2, service.inspect("plaza")?.active)
    }

    @Test
    fun `a vanilla candidate that moved off the anchor stays native`() {
        configure("$yaml\nconvert: [NATURAL]")
        floor()
        mock.addPlayer().teleport(location)
        val at = location.clone().add(24.5, 0.0, 8.5)
        val native = world.spawn(at, Horse::class.java, CreatureSpawnEvent.SpawnReason.NATURAL) {}
        assertEquals(1, service.metrics().pending)
        native.teleport(location)
        core.runServerTick()
        assertNull(core.animals().get(native))
        assertEquals(0, core.trackedAnimals())
    }

    @Test
    fun `conversion preserves the native body and never repeats or touches a marked animal`() {
        configure("$yaml\nconvert: [NATURAL]")
        floor()
        mock.addPlayer().teleport(location)
        val at = location.clone().add(24.5, 0.0, 8.5)
        val native = world.spawn(at, Horse::class.java, CreatureSpawnEvent.SpawnReason.NATURAL) {}
        assertNull(core.animals().get(native))
        core.runServerTick()
        val id = checkNotNull(core.animals().get(native)).id
        assertEquals(
            "ambient",
            core
                .animals()
                .get(native)
                ?.profile
                ?.id,
        )
        CreatureSpawnEvent(native, CreatureSpawnEvent.SpawnReason.NATURAL).callEvent()
        core.runServerTick()
        assertEquals(id, core.animals().get(native)?.id)
        assertNotNull(service.anchor(id))
    }
}
