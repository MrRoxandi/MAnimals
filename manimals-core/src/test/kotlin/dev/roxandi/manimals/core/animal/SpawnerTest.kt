package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimalMaterialized
import dev.roxandi.manimals.api.AnimalSpawnFailed
import dev.roxandi.manimals.api.AnimalSpawnRequest
import dev.roxandi.manimals.api.AnimalSpawned
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.ModelStatus
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RetirementResult
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.command.MaCommands
import dev.roxandi.manimals.core.db.Database
import dev.roxandi.manimals.testkit.FakeModelBackend
import dev.roxandi.manimals.testkit.SeededRandom
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Horse
import org.bukkit.entity.LivingEntity
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.plugin.PluginMock
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.writeText

private const val HORSE_FILE = """
body: { type: HORSE, movement: ground }
genes:
  speed: { min: 0.18, max: 0.34, sd: 0.02 }
  lifespan: { min: 1d, max: 2d }
  color: { alleles: [W, B], dominance: W > B }
personality: { bravery: 0.2, sociability: 0.8 }
breeds:
  arab: { genes: { speed: { mean: 0.3 } } }
"""

abstract class SpawnerFixture {
    @TempDir
    lateinit var root: Path

    protected lateinit var mock: ServerMock
    protected lateinit var plugin: PluginMock
    protected lateinit var core: MAnimalsCore
    protected lateinit var location: Location
    protected val logs = mutableListOf<String>()
    protected val removedGoals = mutableListOf<UUID>()
    protected val cores = mutableListOf<MAnimalsCore>()
    protected val horse = NamespacedId.of("horse")

    @BeforeEach
    fun setUp() {
        mock = MockBukkit.mock()
        plugin = MockBukkit.createMockPlugin("MAnimals")
        val world = BodyWorld(mock).also(mock::addWorld)
        location = Location(world, 0.0, 5.0, 0.0)
        root.resolve("species").createDirectories()
        root.resolve("species/horse.yml").writeText(HORSE_FILE)
        root.resolve("species/drake.yml").writeText(
            "body: { type: carrier, hitbox: { width: 3, height: 2 }, movement: flying }",
        )
        val goals = GoalController { mob, names -> if (names.isNotEmpty()) removedGoals.add(mob.uniqueId) }
        core = MAnimalsCore(plugin, root, SeededRandom(1), goals) { logs += it }.also { cores += it }
        core.onLoad(emptyList())
        core.onEnable()
    }

    @AfterEach
    fun tearDown() {
        cores.forEach { it.onDisable() }
        cores.clear()
        MockBukkit.unmock()
    }

    protected fun spawn(): Individual = core.spawner().spawn(horse, location, "arab") as Individual
}

class CarrierAdmissionTest : SpawnerFixture() {
    private val bird = NamespacedId.of("drake")
    private val pack = UUID(1, 2)

    private fun configureBird(model: String = "test_bird") {
        root.resolve("config.yml").writeText("model_readiness: { pack_id: '$pack' }")
        root.resolve("species/drake.yml").writeText(
            """
            body: { type: carrier, hitbox: { width: 3, height: 2 }, movement: flying }
            model: { stages: { adult: { model: $model } } }
            breeds: { silver: { variants: { pale: { textures: absent } } } }
            """.trimIndent(),
        )
        assertFalse(core.reload().failed)
        core.models = FakeModelBackend()
    }

    @Test
    fun `a tracker failure after native creation rolls back only the new carrier`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        val backend = checkNotNull(core.models)
        core.models =
            object : ModelBackend by backend {
                override fun spawnTracker(
                    entity: Entity,
                    model: NamespacedId,
                ): ModelTracker = error("renderer replaced")
            }
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        assertNull(core.spawner().spawn(bird, location))
        assertFalse(location.world.entities.any { it.type == EntityType.PIG && it.isValid })
        assertEquals(0, core.trackedAnimals())
        assertTrue(logs.any { "renderer replaced" in it })
    }

    @Test
    fun `changing pack identity rejects earlier confirmations and birth needs its own stage asset`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        val file = root.resolve("species/drake.yml")
        file.writeText(
            "body: {type: carrier, hitbox: {width: 1, height: 1}, movement: flying}\n" +
                "model: {stages: {baby: {model: absent, duration: 1d}, adult: {model: test_bird}}}",
        )
        assertFalse(core.reload().failed)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        assertEquals(ModelStatus.READY, core.modelReadiness().check(bird, null, player.uniqueId))
        val child = Offspring(emptyMap(), emptySet(), emptyMap())
        assertNull(core.spawner().spawnOffspring(bird, location, child))
        root.resolve("config.yml").writeText("model_readiness: { pack_id: '${UUID(3, 4)}' }")
        assertFalse(core.reload().failed)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        assertEquals(ModelStatus.UNKNOWN, core.modelReadiness().pack(player.uniqueId))
        assertNull(core.spawner().spawn(bird, location))
        assertEquals(0, core.trackedAnimals())
    }

    @Test
    @Tag("MA-S12")
    fun `a concurrent backend invalidation inside an asset lookup refuses stale results`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        val backend = checkNotNull(core.models)
        core.models =
            object : ModelBackend by backend {
                override fun hasModel(model: NamespacedId): Boolean {
                    val found = backend.hasModel(model)
                    CompletableFuture.runAsync { core.models = null }.get(5, TimeUnit.SECONDS)
                    return found
                }
            }
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        assertNull(core.spawner().spawn(bird, location))
        assertTrue(logs.any { "STALE" in it })
        assertEquals(0, core.trackedAnimals())
    }

    @Test
    fun `validation reports missing textures without rejecting the last usable content`() {
        configureBird()
        val report = core.validate()
        assertFalse(report.failed)
        assertTrue(report.matrix.any { "model_readiness" in it && "absent" in it && "MISSING" in it })
    }

    @Test
    fun `validation locates each effective breed and variant asset even when overridden names coincide`() {
        configureBird()
        // The inline pale texture "absent" is overridden. Only the breed's model still uses that name.
        root.resolve("breeds/drake").createDirectories().resolve("silver.yml").writeText(
            """
            model:
              stages:
                adult:
                  model: absent
            variants:
              pale:
                model: pale_base
                stages: { adult: { model: gray_base } }
            """.trimIndent(),
        )
        val variants = root.resolve("variants/drake").createDirectories()
        variants.resolve("gray.yml").writeText("weight: 2\nmodel: gray_base")
        variants.resolve("silver").createDirectories().resolve("pale.yml").writeText(
            """
            weight: 3
            textures: pale_coat
            stages:
              adult:
                model: pale_adult
            """.trimIndent(),
        )
        val report = core.validate()
        assertFalse(report.failed, report.diagnostics.toString())

        fun checkAsset(
            name: String,
            status: ModelStatus,
            source: String,
        ) {
            val line = report.matrix.single { "model_readiness manimals:$name:" in it }
            assertTrue("$status" in line && "($source)" in line, line)
        }
        checkAsset("absent", ModelStatus.MISSING_MODEL, "breeds/drake/silver.yml:4:14")
        checkAsset("pale_base", ModelStatus.MISSING_MODEL, "breeds/drake/silver.yml:7:12")
        checkAsset("gray_base", ModelStatus.MISSING_MODEL, "variants/drake/gray.yml:2:8")
        checkAsset("pale_coat", ModelStatus.MISSING_TEXTURES, "variants/drake/silver/pale.yml:2:11")
        checkAsset("pale_adult", ModelStatus.MISSING_MODEL, "variants/drake/silver/pale.yml:5:12")
    }

    @Test
    fun `explicit wildcard points to its variant file unless a common appearance replaces it`() {
        configureBird()
        val variants = root.resolve("variants/drake").createDirectories()
        val wildcard = """stages: {"*": {model: missing}}"""
        variants.resolve("gray.yml").writeText("weight: 2\n$wildcard")
        variants.resolve("blue.yml").writeText("$wildcard\nmodel: missing_blue")
        val report = core.validate()
        assertFalse(report.failed, report.diagnostics.toString())
        val gray = report.matrix.single { "model_readiness manimals:missing:" in it }
        val blue = report.matrix.single { "model_readiness manimals:missing_blue:" in it }
        assertTrue("MISSING_MODEL" in gray && "variants/drake/gray.yml:2:23" in gray, gray)
        assertTrue("MISSING_MODEL" in blue && "variants/drake/blue.yml:2:8" in blue, blue)
    }

    @Test
    fun `equal invalid model ids in separate variants retain both source positions`() {
        configureBird()
        val variants = root.resolve("variants/drake").createDirectories()
        variants.resolve("pale.yml").writeText("model: invalid.bbmodel")
        val silver = variants.resolve("silver").createDirectories()
        silver.resolve("pale.yml").writeText("weight: 2\nmodel: invalid.bbmodel")

        val errors = core.validate().diagnostics.filter { it.message == "invalid model id: invalid.bbmodel" }
        assertEquals(
            listOf("variants/drake/pale.yml:1:8", "variants/drake/silver/pale.yml:2:8"),
            errors.map { it.pos.toString() }.sorted(),
        )
    }

    @Test
    fun `a spectator or dead viewer cannot admit a carrier even with a confirmed pack`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        player.gameMode = org.bukkit.GameMode.SPECTATOR
        assertNull(core.spawner().spawn(bird, location))
        player.gameMode = org.bukkit.GameMode.SURVIVAL
        player.health = 0.0
        assertNull(core.spawner().spawn(bird, location))
        assertEquals(0, core.trackedAnimals())
    }

    @Test
    fun `a loaded carrier crosses visibility restrictions independently of viewer changes`() {
        configureBird()
        val first = mock.addPlayer()
        val second = mock.addPlayer()
        first.teleport(location)
        second.teleport(location)
        PlayerResourcePackStatusEvent(first, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        core.profiles().restrict { _, action, at -> action != ProfileAction.VISIBILITY || at.x < 1 }
        val animal = checkNotNull(core.spawner().spawn(bird, location))
        val binder = core.animals() as AnimalBinder
        val body = checkNotNull(binder.bodyOf(animal))
        val animator = checkNotNull(binder.animatorOf(animal))
        binder.animate()
        assertSame(animator, binder.animatorOf(animal))
        body.teleport(location.clone().add(2.0, 0.0, 0.0))
        binder.animate()
        assertNull(binder.animatorOf(animal))
        assertFalse(first.canSee(body))
        PlayerResourcePackStatusEvent(second, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        binder.animate()
        assertFalse(second.canSee(body))
        assertNull(binder.animatorOf(animal))
        body.teleport(location)
        binder.animate()
        val restored = checkNotNull(binder.animatorOf(animal))
        assertTrue(first.canSee(body) && second.canSee(body))
        binder.animate()
        assertSame(restored, binder.animatorOf(animal))
    }

    @Test
    fun `changing viewers updates the carrier in place without restarting its animation`() {
        configureBird()
        val first = mock.addPlayer()
        first.teleport(location)
        val other = mock.addPlayer()
        other.teleport(location)
        PlayerResourcePackStatusEvent(first, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        val animal = checkNotNull(core.spawner().spawn(bird, location))
        val binder = core.animals() as AnimalBinder
        val body = checkNotNull(binder.bodyOf(animal))
        val animator = checkNotNull(binder.animatorOf(animal))
        val backend = core.models as FakeModelBackend
        backend.journal.clear()

        fun tick() {
            repeat(2) { core.runServerTick() }
            assertSame(animator, binder.animatorOf(animal))
            assertTrue(first.canSee(body))
        }

        tick()
        assertFalse(other.canSee(body))
        for (status in listOf(Status.SUCCESSFULLY_LOADED, Status.DISCARDED, Status.SUCCESSFULLY_LOADED)) {
            PlayerResourcePackStatusEvent(other, pack, status).callEvent()
            tick()
            assertEquals(status == Status.SUCCESSFULLY_LOADED, other.canSee(body))
        }
        other.disconnect()
        tick()
        assertFalse(backend.journal.any { it.substringBefore(' ') in setOf("remove", "spawn", "stop") })
    }

    private fun birdWithRefresh(refresh: (ModelTracker, (UUID) -> Boolean) -> Unit): Individual {
        configureBird()
        core.models =
            object : ModelBackend by FakeModelBackend() {
                override fun refreshViewers(
                    tracker: ModelTracker,
                    ready: (UUID) -> Boolean,
                ) = refresh(tracker, ready)
            }
        val first = mock.addPlayer()
        first.teleport(location)
        PlayerResourcePackStatusEvent(first, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        return core.spawner().spawn(bird, location) as Individual
    }

    @Test
    fun `viewer refresh retries a transient failure on the next visit without restarting the animator`() {
        val second = mock.addPlayer()
        val attempts = mutableListOf<ModelTracker>()
        val animal =
            birdWithRefresh { tracker, ready ->
                assertTrue(ready(second.uniqueId))
                attempts += tracker
                if (attempts.size == 1) error("temporary failure")
            }
        val binder = core.animals() as AnimalBinder
        val animator = checkNotNull(binder.animatorOf(animal))
        val body = checkNotNull(binder.bodyOf(animal))
        PlayerResourcePackStatusEvent(second, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        repeat(2) { core.runServerTick() }
        assertEquals(1, attempts.size)
        assertFalse(binder.readyForAdmission(animal, body))
        repeat(2) { core.runServerTick() }
        assertTrue(binder.readyForAdmission(animal, body))
        repeat(6) { core.runServerTick() }
        assertEquals(listOf(animator.tracker, animator.tracker), attempts)
        assertSame(animator, binder.animatorOf(animal))
    }

    @Test
    fun `viewer refresh caps repeated failures and starts fresh for a new generation`() {
        val second = mock.addPlayer()
        val attempts = mutableListOf<Boolean>()
        val animal =
            birdWithRefresh { _, ready ->
                attempts += ready(second.uniqueId)
                if (attempts.last()) error("persistent failure")
            }
        val binder = core.animals() as AnimalBinder
        val body = checkNotNull(binder.bodyOf(animal))
        val animator = checkNotNull(binder.animatorOf(animal))
        PlayerResourcePackStatusEvent(second, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        repeat(20) { core.runServerTick() }
        assertEquals(listOf(true, true, true), attempts)
        assertEquals(1, logs.count { "persistent failure" in it })
        assertFalse(binder.readyForAdmission(animal, body))
        PlayerResourcePackStatusEvent(second, pack, Status.DISCARDED).callEvent()
        repeat(4) { core.runServerTick() }
        assertEquals(listOf(true, true, true, false), attempts)
        assertFalse(second.canSee(body))
        assertSame(animator, binder.animatorOf(animal))
        assertTrue(binder.readyForAdmission(animal, body))
    }

    @Test
    fun `viewer refresh drops stale retries on revocation and unload`() {
        val second = mock.addPlayer()
        val attempts = mutableListOf<Boolean>()
        val animal =
            birdWithRefresh { _, ready ->
                attempts += ready(second.uniqueId)
                if (attempts.size == 2) PlayerResourcePackStatusEvent(second, pack, Status.DISCARDED).callEvent()
                error("failed refresh")
            }
        val binder = core.animals() as AnimalBinder
        val body = checkNotNull(binder.bodyOf(animal))
        PlayerResourcePackStatusEvent(second, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        repeat(6) { core.runServerTick() }
        assertEquals(listOf(true, true, false), attempts)
        assertFalse(second.canSee(body))
        assertFalse(binder.readyForAdmission(animal, body))
        binder.release(body)
        repeat(8) { core.runServerTick() }
        assertEquals(3, attempts.size)
        assertNull(binder.trackerOf(animal))
    }

    @Test
    fun `a join and confirmation within one batch retry the missed viewer on the same vanilla tracker`() {
        root.resolve("species/horse.yml").writeText(HORSE_FILE + "\nmodel: {stages: {adult: {model: test_quadruped}}}")
        configureBird()
        val confirmed = mutableListOf<ModelTracker>()
        lateinit var secondId: UUID
        core.models =
            object : ModelBackend by FakeModelBackend() {
                override fun refreshViewers(
                    tracker: ModelTracker,
                    ready: (UUID) -> Boolean,
                ) {
                    if (ready(secondId)) confirmed += tracker
                }
            }
        val first = mock.addPlayer()
        PlayerResourcePackStatusEvent(first, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        val animal = spawn()
        val binder = core.animals() as AnimalBinder
        val tracker = checkNotNull(binder.trackerOf(animal))
        val second = mock.addPlayer()
        secondId = second.uniqueId
        PlayerResourcePackStatusEvent(second, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        repeat(4) { core.runServerTick() }
        assertSame(tracker, binder.trackerOf(animal))
        assertEquals(listOf(tracker), confirmed)
    }

    @Test
    fun `a vanilla body loses its tracker for everyone until all online viewers confirm`() {
        root.resolve("species/horse.yml").writeText(HORSE_FILE + "\nmodel: {stages: {adult: {model: test_quadruped}}}")
        configureBird()
        val first = mock.addPlayer()
        first.teleport(location)
        PlayerResourcePackStatusEvent(first, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        val animal = spawn()
        val binder = core.animals() as AnimalBinder
        val body = checkNotNull(binder.bodyOf(animal))
        val backend = core.models as FakeModelBackend

        fun checkView(custom: Boolean) {
            repeat(2) { core.runServerTick() }
            assertEquals(if (custom) "test_quadruped" else null, backend.modelOn(body))
            val expected = if (custom) ModelStatus.READY else ModelStatus.VANILLA
            assertEquals(expected, core.modelReadiness().check(animal, first.uniqueId))
            assertTrue(body.isValid && !body.isInvisible)
        }

        checkView(true)
        val other = mock.addPlayer()
        checkView(false)
        PlayerResourcePackStatusEvent(other, pack, Status.DECLINED).callEvent()
        checkView(false)
        assertTrue(other.canSee(body))
        PlayerResourcePackStatusEvent(other, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        checkView(true)
        PlayerResourcePackStatusEvent(other, pack, Status.DISCARDED).callEvent()
        checkView(false)
        other.disconnect()
        checkView(true)
    }

    @Test
    fun `zero simulation allowance still updates one body at a time after a viewer loses the pack`() {
        root.resolve("species/horse.yml").writeText(HORSE_FILE + "\nmodel: {stages: {adult: {model: test_quadruped}}}")
        configureBird()
        root.resolve("config.yml").writeText(
            "model_readiness: { pack_id: '$pack' }\nsimulation: {budget: {max_animals: 0}}",
        )
        assertFalse(core.reload().failed)
        val player = mock.addPlayer()
        player.teleport(location)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        val native = spawn()
        val carrier = checkNotNull(core.spawner().spawn(bird, location))
        val binder = core.animals() as AnimalBinder
        val horseBody = checkNotNull(binder.bodyOf(native))
        val birdBody = checkNotNull(binder.bodyOf(carrier))
        assertNotNull(binder.trackerOf(native))
        assertTrue(player.canSee(birdBody))

        PlayerResourcePackStatusEvent(player, pack, Status.DISCARDED).callEvent()
        repeat(2) { core.runServerTick() }
        assertTrue((binder.trackerOf(native) == null) xor !player.canSee(birdBody))
        repeat(2) { core.runServerTick() }
        assertNull(binder.trackerOf(native))
        assertFalse(player.canSee(birdBody))
        assertSame(horseBody, binder.bodyOf(checkNotNull(binder.loaded(native.id))))
        assertSame(birdBody, binder.bodyOf(checkNotNull(binder.loaded(carrier.id))))
    }

    @Test
    fun `viewer readiness is scoped to the current pack and connection and stale redraws keep the body`() {
        configureBird()
        val player = mock.addPlayer()
        val other = mock.addPlayer()
        player.teleport(location)
        other.teleport(location)
        val service = core.modelReadiness()
        assertEquals(ModelStatus.UNKNOWN, service.check(bird, null, player.uniqueId))
        PlayerResourcePackStatusEvent(other, pack, Status.DECLINED).callEvent()
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        assertEquals(ModelStatus.DECLINED, service.check(bird, null, other.uniqueId))
        assertEquals(ModelStatus.READY, service.check(bird, null, player.uniqueId))
        val animal = checkNotNull(core.spawner().spawn(bird, location))
        val body = checkNotNull((core.animals() as AnimalBinder).bodyOf(animal)) as LivingEntity
        assertFalse(body.isVisibleByDefault)
        assertFalse(body.isInvisible)
        assertTrue(player.canSee(body))
        assertFalse(other.canSee(body))
        val backend = core.models
        core.models = null
        core.runServerTick()
        core.runServerTick()
        assertTrue(body.isInvisible)
        assertNotNull(core.animals().loaded(animal.id))
        core.models = backend
        assertEquals(ModelStatus.UNKNOWN, service.check(bird, null, player.uniqueId))
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        repeat(2) { core.runServerTick() }
        assertFalse(body.isInvisible)
        PlayerResourcePackStatusEvent(player, pack, Status.DISCARDED).callEvent()
        repeat(2) { core.runServerTick() }
        assertFalse(player.canSee(body))
        assertNotNull(core.animals().loaded(animal.id))
        player.disconnect()
        assertEquals(ModelStatus.UNKNOWN, service.check(bird, null, player.uniqueId))
    }

    @Test
    fun `stored release rechecks the saved variant while an existing world carrier survives missing resources`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        val data = Individual(UUID(1, 21), bird, null, 2, emptyMap())
        val body = PigBody(mock, stored = true)
        body.location = location
        val codec = IndividualCodec()
        val pdc = body.persistentDataContainer
        pdc.set(NamespacedKey("manimals", "carrier"), PersistentDataType.BOOLEAN, true)
        codec.write(pdc, data)
        assertFalse(core.spawnStored(body, location))
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        codec.write(pdc, data.copy(breed = "silver", variant = "pale"))
        assertFalse(core.spawnStored(body, location))
        assertEquals(0, core.trackedAnimals())
        codec.write(pdc, data)
        assertTrue(core.spawnStored(body, location))
        val binder = core.animals() as AnimalBinder
        assertFalse(core.spawnStored(body, location))
        assertTrue(body.isValid)
        binder.release(body)
        core.models = null
        binder.bind(body)
        assertTrue(body.isInvisible)
        assertEquals(data.id, binder.get(body)?.id)
        assertEquals(data.id, codec.read(pdc)?.id)
    }

    @Test
    fun `a stored copy loses admission during native spawn without binding or consuming its identity`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        val body = PigBody(mock, stored = true)
        body.location = location
        val data = Individual(UUID(1, 21), bird, null, 2, emptyMap())
        val codec = IndividualCodec()
        codec.write(body.persistentDataContainer, data)
        body.persistentDataContainer.set(NamespacedKey("manimals", "carrier"), PersistentDataType.BOOLEAN, true)
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: CreatureSpawnEvent) {
                    if (event.entity === body) core.models = null
                }
            },
            plugin,
        )
        assertFalse(core.spawnStored(body, location))
        assertFalse(body.isValid)
        assertEquals(0, core.trackedAnimals())
        assertEquals(data.id, codec.read(body.persistentDataContainer)?.id)
    }

    @Test
    fun `a renderer disappearing during its availability check cannot bypass admission or validation`() {
        configureBird()
        val backend = checkNotNull(core.models)
        core.models =
            object : ModelBackend by backend {
                override fun hasModel(model: NamespacedId): Boolean = error("renderer unavailable")
            }
        val player = mock.addPlayer()
        player.teleport(location)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        assertNull(core.spawner().spawn(bird, location))
        assertEquals(ModelStatus.BACKEND_UNAVAILABLE, core.modelReadiness().check(bird, null, player.uniqueId))
        assertTrue(core.validate().matrix.any { "BACKEND_UNAVAILABLE" in it })
    }

    @Test
    fun `invalid pack and colliding model ids keep the last content`() {
        configureBird()
        val before = core.snapshot()
        root.resolve("config.yml").writeText("model_readiness: { pack_id: nope }")
        assertTrue(core.reload().failed)
        root.resolve("config.yml").writeText("")
        val conflicting = HORSE_FILE + "\nmodel: {stages: {adult: {model: 'farm:test_bird'}}}"
        root.resolve("species/horse.yml").writeText(conflicting)
        assertTrue(core.reload().failed)
        assertTrue(before === core.snapshot())
    }

    @Test
    fun `a listener removing the materialized carrier cannot leave a successful spawn or a live binding`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun after(event: AnimalMaterialized) {
                    if (event.species == bird) checkNotNull(mock.getEntity(event.bodyId)).remove()
                }
            },
            plugin,
        )
        assertNull(core.spawner().spawn(bird, location))
        assertEquals(0, core.trackedAnimals())
    }

    @Test
    fun `swapping confirmed viewers during materialization rejects the stale carrier and allows a retry`() {
        configureBird()
        val first = mock.addPlayer()
        val second = mock.addPlayer()
        first.teleport(location)
        second.teleport(location)
        PlayerResourcePackStatusEvent(first, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        val successes = mutableListOf<UUID>()
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun after(event: AnimalMaterialized) {
                    if (event.species != bird) return
                    PlayerResourcePackStatusEvent(first, pack, Status.DISCARDED).callEvent()
                    PlayerResourcePackStatusEvent(second, pack, Status.SUCCESSFULLY_LOADED).callEvent()
                }

                @EventHandler
                fun spawned(event: AnimalSpawned) {
                    successes += event.bodyId
                }
            },
            plugin,
        )
        assertNull(core.spawner().spawn(bird, location))
        assertTrue(successes.isEmpty())
        assertEquals(0, core.trackedAnimals())
        assertFalse(location.world.entities.any { it.type == EntityType.PIG && it.isValid })

        val retry = checkNotNull(core.spawner().spawn(bird, location))
        val body = checkNotNull((core.animals() as AnimalBinder).bodyOf(retry))
        assertEquals(listOf(body.uniqueId), successes)
        assertFalse(first.canSee(body))
        assertTrue(second.canSee(body))
    }

    @Test
    fun `a fresh pack response after materialization cannot authorize the previous tracker`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun after(event: AnimalMaterialized) {
                    if (event.species != bird) return
                    core.models = FakeModelBackend()
                    PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
                }
            },
            plugin,
        )
        assertNull(core.spawner().spawn(bird, location))
        assertEquals(0, core.trackedAnimals())
    }

    @Test
    fun `native listener pack loss cancels a new carrier`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: CreatureSpawnEvent) {
                    if (event.entityType == EntityType.PIG) {
                        PlayerResourcePackStatusEvent(player, pack, Status.DECLINED).callEvent()
                    }
                }
            },
            plugin,
        )
        assertNull(core.spawner().spawn(bird, location))
        assertEquals(0, core.trackedAnimals())
        assertFalse(location.world.entities.any { it.type == EntityType.PIG && it.isValid })
    }

    @Test
    @Tag("MA-S01")
    fun `vanilla spawns without assets while an unconfigured or missing model blocks carriers`() {
        assertNotNull(spawn())
        assertNull(core.spawner().spawn(bird, location))
        configureBird("absent")
        val player = mock.addPlayer()
        player.teleport(location)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        assertNull(core.spawner().spawn(bird, location))
        assertEquals(1, core.trackedAnimals())
    }

    @Test
    @Tag("MA-S12")
    fun `only a nearby viewer with this pack can admit a carrier and all selected assets must exist`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        val service = core.spawner()
        assertNull(service.spawn(bird, location))
        PlayerResourcePackStatusEvent(player, UUID(1, 3), Status.SUCCESSFULLY_LOADED).callEvent()
        assertNull(service.spawn(bird, location))
        for (status in listOf(Status.DECLINED, Status.ACCEPTED, Status.FAILED_DOWNLOAD)) {
            PlayerResourcePackStatusEvent(player, pack, status).callEvent()
            assertNull(service.spawn(bird, location))
        }
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        assertNull(service.spawn(bird, location, "silver"))
        player.teleport(location.clone().add(300.0, 0.0, 0.0))
        assertNull(service.spawn(bird, location))
        player.teleport(location)
        assertNotNull(service.spawn(bird, location))
        assertEquals(1, core.trackedAnimals())
    }

    @Test
    @Tag("MA-S12")
    fun `a reload inside the spawn request cannot admit a stale model`() {
        configureBird()
        val player = mock.addPlayer()
        player.teleport(location)
        PlayerResourcePackStatusEvent(player, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalSpawnRequest) {
                    if (event.spawn.species == bird) core.models = null
                }
            },
            plugin,
        )
        assertNull(core.spawner().spawn(bird, location))
        assertEquals(0, core.trackedAnimals())
    }
}

class SpawnerTest : SpawnerFixture() {
    private val individualKey = NamespacedKey("manimals", "individual")

    private fun horses() = location.world.entities.filterIsInstance<Horse>()

    private val database: Database
        get() {
            val field = core.javaClass.getDeclaredField("databaseValue")
            field.isAccessible = true
            return field.get(core) as Database
        }

    private fun cityAnimals(count: Int): List<UUID> {
        root.resolve("profiles").createDirectories().resolve("city.yml").writeText(
            "lifecycle: ephemeral\ncapabilities: {}",
        )
        assertFalse(core.reload().failed)
        return List(count) { checkNotNull(core.spawner().spawnProfile(horse, location, "city")).id }
    }

    @Test
    fun `malformed SQL owners protect their bodies even when no module data is present`() {
        val ids = cityAnimals(2)
        val index = checkNotNull(core.ownerIndex())
        ids.forEach { index.put(OwnedAnimal(it, UUID(1, 2), horse, null, null, 0.0, 0.0, 0.0, 1)) }
        database.write {
            exec("UPDATE owners_index SET species = '' WHERE animal = '${ids.first()}'")
            exec("UPDATE owners_index SET world = 'broken' WHERE animal = '${ids.last()}'")
        }
        val results = ids.map { core.animals().retire(it).toCompletableFuture() }
        mock.scheduler.performTicks(1)
        mock.scheduler.waitAsyncTasksFinished()
        mock.scheduler.performTicks(1)
        assertEquals(List(2) { RetirementResult.UNAVAILABLE }, results.map { it.getNow(null) })
        assertEquals(ids, ids.map { core.animals().loaded(it)?.id })
    }

    private fun pendingRetirements(ids: List<UUID>): List<CompletableFuture<RetirementResult>> {
        // MockBukkit's waitAsyncTasksFinished also runs queued main-thread commits.
        mock.scheduler.waitAsyncTasksFinished()
        val results = ids.map { core.animals().retire(it).toCompletableFuture() }
        runBlocking {
            withTimeout(5_000) {
                while (mock.scheduler.pendingTasks.size < ids.size && results.none { it.isDone }) delay(1)
            }
        }
        assertTrue(results.none { it.isDone })
        return results
    }

    @Test
    fun `retirement cannot claim a body between write submission and invalidation`() {
        val ids = cityAnimals(3)
        val index = checkNotNull(core.ownerIndex())
        val journal = checkNotNull(core.pedigree())
        val results = pendingRetirements(ids)
        val db = database
        val invalidate = db.onAnimalRecord
        val queued = CountDownLatch(2)
        val resume = CountDownLatch(1)
        db.onAnimalRecord = {
            queued.countDown()
            check(resume.await(10, TimeUnit.SECONDS))
            invalidate(it)
        }
        val owner = OwnedAnimal(ids[0], UUID(1, 2), horse, null, null, 0.0, 0.0, 0.0, 1)
        val put = CompletableFuture.runAsync { index.put(owner) }
        val note = CompletableFuture.runAsync { journal.note(ids[1], 1, JournalKind.NOTE, "claimed") }
        try {
            assertTrue(queued.await(5, TimeUnit.SECONDS))
            mock.scheduler.performTicks(1)
            assertEquals(
                listOf(RetirementResult.PROTECTED, RetirementResult.PROTECTED, RetirementResult.RETIRED),
                results.map { it.getNow(null) },
            )
            assertEquals(ids.take(2), ids.mapNotNull { core.animals().loaded(it)?.id })
        } finally {
            resume.countDown()
            db.onAnimalRecord = invalidate
            CompletableFuture.allOf(put, note).get(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `owner and journal changes after SQL checks prevent removal on the entity thread`() {
        root.resolve("profiles").createDirectories().resolve("city.yml").writeText(
            "lifecycle: ephemeral\ncapabilities: {}",
        )
        assertFalse(core.reload().failed)
        val animals = List(3) { checkNotNull(core.spawner().spawnProfile(horse, location, "city")) }
        val results = pendingRetirements(animals.map { it.id })
        checkNotNull(core.pedigree()).note(animals[0].id, 1, JournalKind.NOTE, "new")
        val owner = mock.addPlayer().uniqueId
        checkNotNull(core.ownerIndex()).put(OwnedAnimal(animals[1].id, owner, horse, null, null, 0.0, 0.0, 0.0, 1))
        mock.scheduler.performTicks(1)
        assertEquals(
            listOf(RetirementResult.PROTECTED, RetirementResult.PROTECTED, RetirementResult.RETIRED),
            results.map { it.getNow(null) },
        )
        assertEquals(2, horses().count { it.isValid })
        assertTrue(checkNotNull(core.pedigree()).journal(animals.last().id).isEmpty())
    }

    @Test
    fun `a SQL journal alone excludes an ephemeral body from explicit retirement`() {
        root.resolve("profiles").createDirectories().resolve("city.yml").writeText(
            "lifecycle: ephemeral\ncapabilities: {}",
        )
        assertFalse(core.reload().failed)
        val animal = checkNotNull(core.spawner().spawnProfile(horse, location, "city"))
        checkNotNull(core.pedigree()).note(animal.id, 1, JournalKind.NOTE, "protected")
        val result = core.animals().retire(animal.id).toCompletableFuture()
        mock.scheduler.performTicks(1)
        mock.scheduler.waitAsyncTasksFinished()
        mock.scheduler.performTicks(1)
        assertEquals(RetirementResult.PROTECTED, result.getNow(null))
        assertEquals(animal.id, core.animals().loaded(animal.id)?.id)
    }

    @Test
    fun `spawn veto and native cancellation publish one failure each and restore never spawns again`() {
        val requested = mutableListOf<java.util.UUID>()
        val results = mutableListOf<String>()
        val listener =
            object : Listener {
                @EventHandler
                fun request(e: AnimalSpawnRequest) {
                    requested += e.spawn.id
                    if (requested.size == 1) e.isCancelled = true
                }

                @EventHandler
                fun native(e: CreatureSpawnEvent) {
                    if (requested.size == 2) e.isCancelled = true
                }

                @EventHandler
                fun success(e: AnimalSpawned) {
                    results += "${e.spawn.id}:${e.bodyId}"
                }

                @EventHandler
                fun failure(e: AnimalSpawnFailed) {
                    results += "${e.spawn.id}:${e.reason}"
                }
            }
        mock.pluginManager.registerEvents(listener, plugin)
        repeat(2) { assertNull(core.spawner().spawn(horse, location)) }
        val animal = spawn()
        val binder = core.animals() as AnimalBinder
        val body = checkNotNull(binder.bodyOf(animal))
        binder.release(body)
        repeat(2) { binder.bind(body) }
        assertEquals(3, requested.distinct().size)
        assertEquals(animal.id, requested.last())
        assertEquals(
            listOf("${requested[0]}:VETO", "${requested[1]}:CANCELLED", "${animal.id}:${body.uniqueId}"),
            results,
        )
    }

    @Test
    @Tag("MA-S02")
    fun `missing incompatible and region denied profiles never create a body`() {
        root.resolve("profiles").createDirectories().resolve("city.yml").writeText(
            "species: [manimals:horse]\nlifecycle: ephemeral\ncapabilities: {behavior: true}",
        )
        assertFalse(core.reload().failed)
        val profiles = core.profiles()
        val spawner = core.spawner()
        val child = Offspring(emptyMap(), emptySet(), emptyMap())
        assertNull(profiles.resolve("city", NamespacedId.of("drake")))
        assertNull(profiles.resolve("legacy", NamespacedId.of("missing")))
        assertNull(spawner.spawnProfile(horse, location, "missing"))
        assertNull(spawner.spawnOffspringProfile(horse, location, child, "city"))
        for (blocked in listOf(ProfileAction.SPAWN, ProfileAction.ENTER)) {
            profiles
                .restrict { _, action, at ->
                    at.x = 50.0
                    action != blocked
                }.use {
                    assertNull(spawner.spawnProfile(horse, location, "city"))
                    assertEquals(0.0, location.x)
                }
        }
        assertTrue(horses().isEmpty())
        val spawned = checkNotNull(spawner.spawnProfile(horse, location, "city"))
        assertEquals(
            "city",
            core
                .animals()
                .get(horses().single())
                ?.profile
                ?.id,
        )
        assertTrue(profiles.change(spawned, "legacy"))
        assertFalse(profiles.change(checkNotNull(core.animals().loaded(spawned.id)), "city"))
    }

    @Test
    @Tag("MA-S02")
    fun `veto stale snapshot and missing profile protect the last checkpoint`() {
        val file = root.resolve("profiles").createDirectories().resolve("quiet.yml")
        val text = "capabilities: {}\npolicies: {damage: safe}"
        file.writeText(text)
        assertFalse(core.reload().failed)
        val policies = core.profiles()
        val original = spawn()
        val body = horses().single()
        for (blocked in listOf(ProfileAction.CHANGE, ProfileAction.ENTER)) {
            policies.restrict { _, action, _ -> action != blocked }.use {
                assertFalse(policies.change(original, "quiet"))
            }
        }
        assertFalse(policies.change(original, "missing"))
        assertFalse(policies.change(original, "legacy"))
        assertTrue(policies.change(original, "quiet"))
        assertFalse(policies.change(original, "legacy"))
        val quiet = checkNotNull(core.animals().loaded(original.id))
        assertTrue(quiet.genes.isEmpty())
        file.deleteExisting()
        assertFalse(core.reload().failed)
        assertNull(core.control().profile(quiet))
        assertNull(core.animals().get(body))
        assertFalse(policies.change(quiet, "legacy"))
        val saved = checkNotNull(IndividualCodec().read(body.persistentDataContainer))
        assertEquals("quiet", saved.profile.id)
        assertEquals(original.genes, saved.genes)
        file.writeText(text)
        assertFalse(core.reload().failed)
        assertFalse(policies.change(quiet, "legacy"))
        assertTrue(policies.change(checkNotNull(core.animals().get(body)), "legacy"))
        assertEquals(original.genes, core.animals().loaded(original.id)?.genes)
    }

    @Test
    @Tag("R-GEN-06")
    fun `only validated inherited data may spawn a body in the destination chunk`() {
        val spawner = core.spawner()
        val child =
            Offspring(
                mapOf("speed" to Gene.Number(0.25), "color" to Gene.Alleles("W", "B")),
                emptySet(),
                mapOf("bravery" to 0.4),
            )
        assertNull(spawner.spawnOffspring(NamespacedId.of("unknown"), location, child, null))
        assertNull(spawner.spawnOffspring(horse, location, child, "unknown"))
        val invalid =
            listOf(
                "unknown" to Gene.Number(1.0),
                "speed" to Gene.Number(Double.NaN),
                "speed" to Gene.Alleles("W", "B"),
                "color" to Gene.Number(1.0),
                "color" to Gene.Alleles("C", "W"),
                "color" to Gene.Alleles("W", "C"),
            )
        invalid.forEach { assertNull(spawner.spawnOffspring(horse, location, child.copy(genes = mapOf(it)), null)) }
        assertNull(spawner.spawnOffspring(horse, location, child.copy(traits = setOf("missing")), null))
        assertNull(spawner.spawnOffspring(horse, location, child.copy(personality = mapOf("bravery" to -1.0)), null))
        assertTrue(horses().isEmpty())
        val newborn = checkNotNull(spawner.spawnOffspring(horse, location, child, "arab"))
        assertTrue(newborn.genes.entries.containsAll(child.genes.entries))
        assertEquals(1, horses().size)
    }

    @Test
    @Tag("R-CFG-15")
    fun `pack commands freeze and restore only the namespaced horse`() {
        val pack = root.resolve("packs/farm").createDirectories()
        pack.resolve("pack.yml").writeText("id: farm\nversion: 1.2.0\nauthors: [Ada]")
        pack
            .resolve("species")
            .createDirectories()
            .resolve("horse.yml")
            .writeText(HORSE_FILE)
        core.reload()
        val commands = MaCommands(core, mock)

        fun run(line: String) = commands.handle(mock.consoleSender, "pack $line").joinToString()

        assertTrue("farm" in run("list"))
        assertTrue("Ada" in run("info farm"))
        assertEquals(listOf("farm"), commands.suggest(mock.consoleSender, "pack disable fa"))
        val animal = core.spawner().spawn(NamespacedId.of("farm", "horse"), location, "arab") as Individual
        val body = horses().single()
        run("disable farm")
        core.reload()
        assertNull(core.animals().get(body))
        assertEquals(animal.id, IndividualCodec().read(body.persistentDataContainer)?.id)
        assertTrue(horse in checkNotNull(core.snapshot()).species)
        run("enable farm")
        assertEquals(animal.id, (core.animals().get(body) as Individual).id)
    }

    @Test
    @Tag("R-SPC-05")
    fun `a spawn writes the individual on the body`() {
        val animal = spawn()
        val body = horses().single()

        assertTrue(body.persistentDataContainer.has(individualKey, PersistentDataType.TAG_CONTAINER))
        assertFalse((body as LivingEntity).removeWhenFarAway)
        assertEquals(animal, core.animals().get(body))
        assertEquals(horse, animal.species)
        assertEquals("arab", animal.breed)
        assertEquals(setOf("speed", "lifespan", "color"), animal.genes.keys)
    }

    @Test
    @Tag("R-SPC-01")
    fun `genes of a spawned animal stay inside the bounds of the species`() {
        val animals = List(200) { spawn() }
        animals.forEach { animal ->
            assertTrue((animal.genes["speed"] as Gene.Number).value in 0.18..0.34)
            val lifespan = (animal.genes["lifespan"] as Gene.Number).value
            assertTrue(lifespan in 1_728_000.0..3_456_000.0)
            assertEquals(lifespan, Math.floor(lifespan))
        }
        val colors = animals.map { it.genes["color"] as Gene.Alleles }.flatMap { listOf(it.first, it.second) }
        assertEquals(setOf("W", "B"), colors.toSet())
        assertEquals(200, animals.map { it.id }.toSet().size)
        assertTrue(animals.map { it.genes["speed"] }.toSet().size > 100)
    }

    @Test
    @Tag("R-SPC-01")
    fun `narrowed bounds limit what is read and leave the saved number`() {
        val saved = (spawn().genes.getValue("speed") as Gene.Number).value
        val body = horses().single()
        root.resolve("species/horse.yml").writeText(
            HORSE_FILE
                .replace("min: 0.18, max: 0.34, sd: 0.02", "min: 0.5, max: 0.6")
                .replace("mean: 0.3", "mean: 0.55"),
        )
        core.reload()

        assertEquals(Gene.Number(0.5), (core.animals().get(body) as Individual).genes["speed"])
        assertEquals(Gene.Number(saved), IndividualCodec().read(body.persistentDataContainer)?.genes?.get("speed"))
    }

    @Test
    @Tag("R-GEN-06")
    fun `a breed mean rolls a normal gene around it inside the bounds`() {
        val speeds = List(400) { (spawn().genes.getValue("speed") as Gene.Number).value }

        assertTrue(speeds.all { it in 0.18..0.34 }, "a speed left the bounds")
        assertEquals(0.3, speeds.average(), 0.01)
    }

    @Test
    @Tag("R-PERS-02")
    fun `a spawned animal gets a character around the mean of its species`() {
        val animals = List(50) { spawn() }
        animals.forEach { animal ->
            assertEquals(
                setOf("bravery", "aggression", "sociability", "curiosity", "docility"),
                animal.personality.keys,
            )
            assertTrue(animal.personality.getValue("bravery") in 0.05..0.35)
            assertTrue(animal.personality.getValue("sociability") in 0.65..0.95)
        }
        assertTrue(animals.map { it.personality.getValue("bravery") }.toSet().size > 10)
        assertEquals(emptyMap<String, Double>(), animals.first().emotions)
        assertEquals(0L, animals.first().emotionsAt)
    }

    @Test
    @Tag("R-SPC-05")
    fun `a vanilla animal is not touched`() {
        val vanilla = location.world.spawnEntity(location, EntityType.HORSE)
        assertNull(core.animals().get(vanilla))
        assertTrue(vanilla.persistentDataContainer.keys.isEmpty())
        assertTrue(logs.none { "frozen" in it })
    }

    @Test
    @Tag("R-SPC-05")
    fun `broken data is not an animal, is kept and is reported once`() {
        val entity = location.world.spawnEntity(location, EntityType.HORSE)
        entity.persistentDataContainer.set(individualKey, PersistentDataType.STRING, "broken")
        assertNull(core.animals().get(entity))
        assertNull(core.animals().get(entity))
        assertEquals("broken", entity.persistentDataContainer.get(individualKey, PersistentDataType.STRING))
        assertEquals(1, logs.count { entity.uniqueId.toString() in it }, logs.toString())
    }

    @Test
    @Tag("R-SPC-06")
    fun `an animal of a removed species is frozen and lives again when it returns`() {
        val animal = spawn()
        val body = horses().single()

        root.resolve("species/horse.yml").deleteExisting()
        core.reload()
        assertNull(core.animals().get(body))
        assertNull(core.animals().get(body))
        assertEquals(1, logs.count { "frozen" in it }, logs.toString())
        // The freeze saves the animal, so its data is read, not compared as a container instance.
        val kept = IndividualCodec().read(body.persistentDataContainer)
        assertEquals(animal.id, kept?.id)
        assertEquals(animal.genes, kept?.genes)
        assertTrue(body.isValid)

        root.resolve("species/horse.yml").writeText(HORSE_FILE)
        core.reload()
        val back = core.animals().get(body) as? Individual
        assertEquals(animal.id, back?.id)
        assertEquals(animal.genes, back?.genes)
    }

    @Test
    fun `a spawn that cannot work gives nothing`() {
        assertNull(core.spawner().spawn(NamespacedId.of("yeti"), location))
        assertNull(core.spawner().spawn(horse, location, "shire"))
        assertTrue(location.world.entities.isEmpty())
        assertEquals(2, logs.count { "cannot spawn" in it }, logs.toString())
    }

    @Test
    fun `a spawn cancelled by another plugin gives nothing and leaves no animal or behavior`() {
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun cancel(event: CreatureSpawnEvent) {
                    event.isCancelled = true
                }
            },
            plugin,
        )
        assertNull(core.spawner().spawn(horse, location))
        assertEquals(0, core.trackedAnimals())
        assertEquals(0, core.trackedBehaviors())
    }

    @Test
    fun `a spawn listener sees the individual before the body is added`() {
        var seen = false
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun spawn(event: CreatureSpawnEvent) {
                    seen = event.entity.persistentDataContainer.has(individualKey, PersistentDataType.TAG_CONTAINER)
                }
            },
            plugin,
        )
        spawn()
        assertTrue(seen, "the spawn listener saw no individual on the body")
    }

    @Test
    fun `the species service shows the content`() {
        assertNotNull(core.species().get(horse))
        assertEquals(
            setOf("drake", "horse"),
            core
                .species()
                .all()
                .map { it.id.path }
                .toSet(),
        )
    }

    @Test
    fun `the game time moves with the server and survives a restart`() {
        mock.scheduler.performTicks(1_500)
        assertEquals(1_500, core.clock.tick)
        core.onDisable()

        val restarted = MAnimalsCore(plugin, root, goals = { _, _ -> }) { logs += it }.also { cores += it }
        restarted.onLoad(emptyList())
        restarted.onEnable()
        assertEquals(1_500, restarted.clock.tick)
    }
}
