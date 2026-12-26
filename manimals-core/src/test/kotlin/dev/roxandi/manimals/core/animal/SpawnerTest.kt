package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimalSpawnFailed
import dev.roxandi.manimals.api.AnimalSpawnRequest
import dev.roxandi.manimals.api.AnimalSpawned
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RetirementResult
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.command.MaCommands
import dev.roxandi.manimals.core.db.Database
import dev.roxandi.manimals.testkit.SeededRandom
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.entity.EntityType
import org.bukkit.entity.Horse
import org.bukkit.entity.LivingEntity
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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

class SpawnerTest {
    @TempDir
    lateinit var root: Path

    private lateinit var mock: ServerMock
    private lateinit var plugin: PluginMock
    private lateinit var core: MAnimalsCore
    private lateinit var location: Location
    private val logs = mutableListOf<String>()
    private val cores = mutableListOf<MAnimalsCore>()
    private val horse = NamespacedId.of("horse")
    private val individualKey = NamespacedKey("manimals", "individual")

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
        core = MAnimalsCore(plugin, root, SeededRandom(1), { _, _ -> }) { logs += it }.also { cores += it }
        core.onLoad(emptyList())
        core.onEnable()
    }

    @AfterEach
    fun tearDown() {
        cores.forEach { it.onDisable() }
        cores.clear()
        MockBukkit.unmock()
    }

    private fun spawn(): Individual = core.spawner().spawn(horse, location, "arab") as Individual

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

    @Test
    fun `retirement cannot claim a body between write submission and invalidation`() {
        val ids = cityAnimals(3)
        val index = checkNotNull(core.ownerIndex())
        val journal = checkNotNull(core.pedigree())
        val results = ids.map { core.animals().retire(it).toCompletableFuture() }
        mock.scheduler.performTicks(1)
        mock.scheduler.waitAsyncTasksFinished()
        assertTrue(results.none { it.isDone })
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
        val results = animals.map { core.animals().retire(it.id).toCompletableFuture() }
        mock.scheduler.performTicks(1)
        mock.scheduler.waitAsyncTasksFinished()
        assertTrue(results.none { it.isDone })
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
