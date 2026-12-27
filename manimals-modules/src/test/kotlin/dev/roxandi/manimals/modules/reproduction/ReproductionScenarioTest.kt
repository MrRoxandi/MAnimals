package dev.roxandi.manimals.modules.reproduction

import dev.roxandi.manimals.api.AgingSpec
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalBirthEvent
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.AnimalSpawnRequest
import dev.roxandi.manimals.api.AnimalSpawned
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Genetics
import dev.roxandi.manimals.api.IncubationSpec
import dev.roxandi.manimals.api.JournalEntry
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.api.Parents
import dev.roxandi.manimals.api.Pedigree
import dev.roxandi.manimals.api.ReproductionSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.api.providers.SeasonProvider
import dev.roxandi.manimals.core.animal.CoreSpawner
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.core.scheduler.nearbyEntities
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.modules.shared.Guard
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Item
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

private val HORSE = NamespacedId.of("horse")
private val HEN = NamespacedId.of("hen")
private val EGG = ItemRef("minecraft", "egg")
private val WHEAT = ItemRef("minecraft", "wheat")
private val STICK = ItemRef("minecraft", "stick")
private val FIRE = ItemRef("minecraft", "campfire")
private val MULE = NamespacedId.of("mule")

// MockBukkit does not implement the lifetime of a dropped item, which fertile eggs switch off.
private class QuietItem(
    server: org.mockbukkit.mockbukkit.ServerMock,
    stack: org.bukkit.inventory.ItemStack,
) : org.mockbukkit.mockbukkit.entity.ItemMock(server, UUID.randomUUID(), stack) {
    override fun setUnlimitedLifetime(unlimited: Boolean) = Unit

    override fun isUnlimitedLifetime(): Boolean = true
}

private class QuietWorld : org.mockbukkit.mockbukkit.world.WorldMock() {
    override fun <T : Entity> spawn(
        location: Location,
        clazz: Class<T>,
        function: java.util.function.Consumer<in T>?,
        reason: org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason,
    ): T {
        val server = checkNotNull(MockBukkit.getMock())
        val body =
            object : HorseMock(server, UUID.randomUUID()) {
                override fun setRemoveWhenFarAway(remove: Boolean) = Unit
            }
        body.location = location
        val entity = clazz.cast(body)
        function?.accept(entity)
        server.registerEntity(body)
        return entity
    }

    override fun dropItem(
        location: Location,
        item: org.bukkit.inventory.ItemStack,
        function: java.util.function.Consumer<in Item>?,
    ): Item {
        val dropped = QuietItem(checkNotNull(MockBukkit.getMock()), item)
        dropped.location = location
        function?.accept(dropped)
        checkNotNull(MockBukkit.getMock()).registerEntity(dropped)
        return dropped
    }
}

private fun female(id: UUID) = SeededRandom(id.leastSignificantBits).nextInt(2) == 0

private class Pony(
    override val id: UUID,
    override val species: NamespacedId,
) : Animal

private val ids = (1L..40L).map { UUID(0, it) }
private val DAM = ids.first(::female)
private val SIRE = ids.first { !female(it) }

private class Rig :
    MAnimals,
    AnimalControl,
    Species,
    Animals,
    Spawner,
    Genetics {
    val regions =
        dev.roxandi.manimals.modules.shared
            .RegionServer()
    val server = MockBukkit.mock(regions)
    val world = QuietWorld().also { server.addWorld(it) }
    val animals = mutableMapOf<UUID, Pair<Animal, HorseMock>>()
    val data = mutableMapOf<UUID, Any>()
    val spawned = mutableListOf<Offspring>()
    val spawnedSpecies = mutableListOf<NamespacedId>()
    val queued = mutableListOf<() -> Unit>()
    var now = 0L
    override val id = NamespacedId.of("rig")

    var incubation = IncubationSpec(100, 50, false, emptySet(), EGG, 2, 5.0, 0.7)
    var canImprint: (UUID) -> Boolean = { true }
    var imprinting = true
    var seasons = emptySet<String>()
    var penalty = 0.0
    var station: NamespacedId? = null
    var brooding = false
    var pedigree: Pedigree? = null
    var noGenetics = false
    var failSpawn = false
    var damPolicy = AnimalProfile.LEGACY
    var duringSpawn: () -> Unit = {}
    var hideHen = false
    var brokenBirth = false
    var broken = false
    val horse
        get() =
            spec(
                HORSE,
                ReproductionSpec(10.0, 50, 2.0, 5, 5, seasons, null, WHEAT, STICK, 8.0, penalty),
                false,
            ).copy(hybrids = mapOf(HEN to MULE))
    val hen
        get() =
            spec(HEN, ReproductionSpec(10.0, 10, 1.0, 5, 5, emptySet(), incubation, null, null, 8.0, 0.0), imprinting)

    fun spec(
        id: NamespacedId,
        reproduction: ReproductionSpec,
        imprinting: Boolean,
    ) = CompiledSpecies(
        id = id,
        name = id.path,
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
        aging = AgingSpec(),
        reproduction = reproduction,
        imprinting = imprinting,
    )

    fun add(
        uuid: UUID,
        species: NamespacedId,
        at: Double,
    ): Animal {
        val body = HorseMock(server, uuid)
        body.location = Location(world, at, 100.0, 0.0)
        server.registerEntity(body)
        return Pony(uuid, species).also { animals[uuid] = it to body }
    }

    override fun gameTick() = now

    var guard: ProtectionProvider? = null

    override fun protection() = guard

    var rights: dev.roxandi.manimals.api.Ownership? = null

    override fun ownership() = rights

    override fun species(): Species = this

    override fun control(): AnimalControl = this

    override fun profile(animal: Animal) = if (animal.id == DAM) damPolicy else animal.profile

    override fun animals(): Animals = this

    var actual: Spawner? = null

    override fun spawner(): Spawner = actual ?: this

    override fun genetics(): Genetics? = if (noGenetics) null else this

    override fun pedigree(): Pedigree? = pedigree

    override fun stationAt(location: Location) = station

    override fun inState(
        animal: Animal,
        path: String,
    ) = brooding

    override fun modules(): Modules = error("not used")

    override fun texts(): Texts = error("not used")

    override fun card() = CardSettings()

    override fun get(entity: Entity): Animal? = animals[entity.uniqueId]?.first

    override fun get(id: NamespacedId): CompiledSpecies? =
        listOf(horse, hen, mule).firstOrNull { it.id == id && !(hideHen && id == HEN) }

    override fun all() = listOf(horse, hen)

    override fun offspring(
        mother: Animal,
        father: Animal,
        seed: Long,
    ) = Offspring(emptyMap(), if (actual == null) setOf("calm") else emptySet(), emptyMap())

    override fun offspring(
        species: NamespacedId,
        mother: Animal,
        father: Animal,
        seed: Long,
    ) = offspring(mother, father, seed)

    override fun spawn(
        species: NamespacedId,
        location: Location,
        breed: String?,
    ): Animal? = null

    override fun spawnOffspring(
        species: NamespacedId,
        location: Location,
        offspring: Offspring,
        breed: String?,
    ): Animal? {
        duringSpawn()
        if (failSpawn || brokenBirth) return null
        spawned += offspring
        spawnedSpecies += species
        return Pony(UUID.randomUUID(), species)
    }

    override fun body(animal: Animal): Mob? = animals[animal.id]?.second

    override fun needs(animal: Animal): Map<NamespacedId, Double> = emptyMap()

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) = Unit

    override fun weight(animal: Animal) = 1.0

    override fun setWeight(
        animal: Animal,
        value: Double,
    ) = Unit

    override fun emit(
        animal: Animal,
        event: String,
        args: Map<String, Any>,
    ) = Unit

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) = Unit

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> readData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
    ): T? = if (broken) throw IllegalArgumentException("broken") else data[animal.id] as T?

    override fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ): Boolean {
        if (!allows(animal, "reproduction")) return false
        data[animal.id] = value
        return true
    }

    override fun <T : Any> reserveData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
        deliver: () -> Boolean,
    ): Boolean {
        val before = data.getValue(animal.id)
        if (profile(animal) !== animal.profile || !writeData(animal, codec, value)) return false
        return deliver().also { if (!it && data[animal.id] === value) data[animal.id] = before }
    }

    val mule = spec(MULE, ReproductionSpec(10.0, 10, 1.0, 5, 5, emptySet(), null, null, null, 8.0, 0.0), false)
    val registries = CoreRegistries()

    fun module(): ReproductionModule {
        val module =
            ReproductionModule(
                this,
                MockBukkit.createMockPlugin(),
                { it() },
                { _, _, task -> queued += task },
                { visit -> world.entities.forEach(visit) },
                ::nearbyEntities,
                canImprint,
            )
        module.onLoad(registries)
        module.onEnable(
            object : ContentSnapshot {
                override val revision: Long = 1
            },
        )
        return module
    }
}

class ReproductionScenarioTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    @Test
    @Tag("R-SIM-05")
    fun `only simulated ticks advance pregnancy and the maternal cooldown after unloading`() {
        val rig = Rig()
        val dam = rig.add(DAM, HORSE, 0.0)
        val sire = rig.add(SIRE, HORSE, 2.0)
        val module = rig.module()
        module.breed(dam, sire) { assertTrue(it) }
        val holder = checkNotNull(rig.body(dam)).persistentDataContainer
        IndividualCodec().write(holder, Individual(DAM, HORSE, null, 1, emptyMap(), seenAt = 5))
        rig.now = 105
        module.onSimulate(SimulationTurn(dam, Lod.SLEEPING, 30, catchUp = true))
        rig.now = 119
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 14))
        assertTrue(rig.spawned.isEmpty())
        rig.now = 120
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1))
        assertEquals(1, rig.spawned.size)
        assertEquals(125L, (rig.data[DAM] as BreedingState).cooldownUntil)
    }

    @Test
    @Tag("R-LIFE-07")
    fun `two horses conceive then the dam gives birth after gestation`() {
        val rig = Rig()
        val dam = rig.add(DAM, HORSE, 0.0)
        val sire = rig.add(SIRE, HORSE, 2.0)
        val module = rig.module()
        var result = false
        module.breed(dam, sire) { result = it }
        assertTrue(result)
        assertEquals(2.0, module.hungerMultiplier(dam))
        assertEquals(1.0, module.hungerMultiplier(sire))
        // A pregnant dam cannot be bred again and cannot be castrated.
        module.breed(dam, sire) { assertFalse(it) }
        assertFalse(module.castrate(dam))
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1))
        assertTrue(rig.spawned.isEmpty())
        rig.now = 50
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1, catchUp = true))
        assertTrue(rig.spawned.isEmpty())
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1))
        assertEquals(setOf("calm"), rig.spawned.single().traits)
        assertEquals(1.0, module.hungerMultiplier(dam))
        assertNull(module.imprint(dam))
    }

    @Test
    @Tag("R-BRG-04")
    fun `a region that denies breeding stops it`() {
        val rig = Rig()
        val dam = rig.add(DAM, HORSE, 0.0)
        val sire = rig.add(SIRE, HORSE, 2.0)
        val module = rig.module()
        val guard = Guard(mutableSetOf(ProtectionFlags.BREED))
        rig.guard = guard
        module.breed(dam, sire) { assertFalse(it) }
        guard.denied.clear()
        var result = false
        module.breed(dam, sire) { result = it }
        assertTrue(result)
    }

    @Test
    fun `animals too far apart or of the same sex do not pair`() {
        val rig = Rig()
        val dam = rig.add(DAM, HORSE, 0.0)
        val far = rig.add(SIRE, HORSE, 50.0)
        val module = rig.module()
        module.breed(dam, far) { assertFalse(it) }
        val twin = rig.add(ids.first { it != DAM && female(it) }, HORSE, 1.0)
        module.breed(dam, twin) { assertFalse(it) }
        module.breed(dam, rig.add(UUID(9, 9), NamespacedId.of("cat"), 1.0)) { assertFalse(it) }
    }

    @Test
    fun `a castrated animal is sterile`() {
        val rig = Rig()
        val sire = rig.add(SIRE, HORSE, 0.0)
        val dam = rig.add(DAM, HORSE, 1.0)
        val module = rig.module()
        assertTrue(module.castrate(sire))
        assertFalse(module.castrate(sire))
        module.breed(dam, sire) { assertFalse(it) }
    }

    @Test
    @Tag("R-LIFE-08")
    fun `a hen lays fertile eggs that hatch with an imprint after incubation`() {
        val rig = Rig()
        val hen = rig.add(DAM, HEN, 0.0)
        val rooster = rig.add(SIRE, HEN, 1.0)
        val player = rig.server.addPlayer().apply { teleport(Location(rig.world, 0.0, 100.0, 0.0)) }
        val module = rig.module()
        module.breed(hen, rooster) { assertTrue(it) }
        rig.now = 10
        module.onSimulate(SimulationTurn(hen, Lod.FULL, 1))
        module.onSimulate(SimulationTurn(hen, Lod.FULL, 1))
        val eggs = rig.world.getEntitiesByClass(Item::class.java).filter { it.itemStack.type == Material.EGG }
        assertEquals(2, eggs.size)
        assertNull(module.imprint(hen))
        // Restarting the module picks the dropped eggs up and ticks them.
        module.onDisable()
        module.onEnable(
            object : ContentSnapshot {
                override val revision: Long = 2
            },
        )
        assertEquals(2, rig.queued.size)
        rig.now = 10 + 100
        rig.queued
            .toList()
            .also { rig.queued.clear() }
            .forEach { it() }
        assertEquals(2, rig.spawned.size)
        assertTrue(rig.world.getEntitiesByClass(Item::class.java).none { it.itemStack.type == Material.EGG })
        assertNotNull(player)
    }

    @Test
    fun `an unused player cannot select partners without permission`() {
        val rig = Rig()
        val dam = rig.add(DAM, HORSE, 0.0)
        val module = rig.module()
        val player: Player = rig.server.addPlayer()
        assertFalse(module.onInteract(dam, player, org.bukkit.inventory.ItemStack(Material.WHEAT)))
    }
}

private class FakePedigree(
    private val kinship: Double,
    private val failure: Boolean = false,
) : Pedigree {
    val births = mutableListOf<UUID>()

    override fun parents(id: UUID): Parents? = null

    override fun ancestors(
        id: UUID,
        generations: Int,
    ): Map<UUID, Parents> = emptyMap()

    override fun inbreeding(
        sire: UUID?,
        dam: UUID?,
        generations: Int,
    ): Double = if (failure) throw java.util.concurrent.ExecutionException(RuntimeException("db")) else kinship

    override fun birth(
        child: UUID,
        sire: UUID?,
        dam: UUID?,
        species: NamespacedId,
        breed: String?,
        tick: Long,
        detail: String,
    ) {
        births += child
    }

    override fun note(
        animal: UUID,
        tick: Long,
        kind: JournalKind,
        detail: String,
    ) = Unit

    override fun journal(
        animal: UUID,
        limit: Int,
    ): List<JournalEntry> = emptyList()
}

private class Veto : org.bukkit.event.Listener {
    var breed = true
    var birth = true

    @org.bukkit.event.EventHandler
    fun breeding(event: dev.roxandi.manimals.api.AnimalBreedEvent) {
        if (breed) event.isCancelled = true
    }

    @org.bukkit.event.EventHandler
    fun birth(event: dev.roxandi.manimals.api.AnimalBirthEvent.Pre) {
        if (birth) event.isCancelled = true
    }
}

class ReproductionBranchesTest {
    @Test
    fun `spawn callbacks may revoke the dam before or after delivery without a duplicate foal`() {
        val rig = Rig()
        val (dam, sire) = pair(rig)
        val module = rig.module()
        val codec = IndividualCodec()
        rig.actual = CoreSpawner(rig, codec, SeededRandom(1)) {}
        module.breed(dam, sire) { assertTrue(it) }
        val original = rig.data[DAM]
        rig.now = 60
        val turn = SimulationTurn(dam, Lod.FULL, 1)
        val children = mutableListOf<UUID>()
        var requests = 0
        val listener =
            object : org.bukkit.event.Listener {
                @org.bukkit.event.EventHandler
                fun before(event: AnimalSpawnRequest) {
                    if (event.spawn.species != HORSE) return
                    if (++requests == 1) rig.damPolicy = AnimalProfile("quiet")
                    module.onSimulate(turn)
                }

                @org.bukkit.event.EventHandler
                fun after(event: AnimalSpawned) {
                    children += event.spawn.id
                    module.onSimulate(turn)
                    rig.damPolicy = AnimalProfile("quiet")
                }
            }
        rig.server.pluginManager.registerEvents(listener, MockBukkit.createMockPlugin())
        module.onSimulate(turn)
        assertEquals(original, rig.data[DAM])
        assertTrue(children.isEmpty())
        repeat(3) {
            rig.damPolicy = AnimalProfile.LEGACY
            module.onSimulate(turn)
        }
        assertEquals(2, requests)
        val child =
            rig.world.entities
                .mapNotNull { codec.read(it.persistentDataContainer) }
                .single()
        assertEquals(listOf(child.id), children)
        assertNull((rig.data[DAM] as BreedingState).pregnancy)
    }

    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private fun pair(rig: Rig): Pair<Animal, Animal> = rig.add(DAM, HORSE, 0.0) to rig.add(SIRE, HORSE, 1.0)

    @Test
    fun `revocation in the pre birth event leaves one pregnancy for a later turn`() {
        val rig = Rig()
        val (dam, sire) = pair(rig)
        val module = rig.module()
        module.breed(dam, sire) { assertTrue(it) }
        rig.now = 60
        val turn = SimulationTurn(dam, Lod.FULL, 1)
        val listener =
            object : org.bukkit.event.Listener {
                @org.bukkit.event.EventHandler
                fun before(event: AnimalBirthEvent.Pre) {
                    if (event.parents.dam == DAM) rig.damPolicy = AnimalProfile("quiet")
                }
            }
        rig.server.pluginManager.registerEvents(listener, MockBukkit.createMockPlugin())
        module.onSimulate(turn)
        assertTrue(rig.spawned.isEmpty())
        assertNotNull((rig.data[DAM] as BreedingState).pregnancy)
        org.bukkit.event.HandlerList
            .unregisterAll(listener)
        rig.damPolicy = AnimalProfile.LEGACY
        repeat(2) { module.onSimulate(turn) }
        assertEquals(1, rig.spawned.size)
        assertNull((rig.data[DAM] as BreedingState).pregnancy)
    }

    @Test
    fun `a cancelled spawn that revokes reproduction keeps the same pregnancy for retry`() {
        val rig = Rig()
        val (dam, sire) = pair(rig)
        val module = rig.module()
        module.breed(dam, sire) { assertTrue(it) }
        val original = rig.data[DAM]
        rig.now = 60
        val turn = SimulationTurn(dam, Lod.FULL, 1)
        rig.failSpawn = true
        rig.duringSpawn = { rig.damPolicy = AnimalProfile("quiet") }
        module.onSimulate(turn)
        assertEquals(original, rig.data[DAM])
        rig.failSpawn = false
        rig.damPolicy = AnimalProfile.LEGACY
        repeat(2) { module.onSimulate(turn) }
        assertEquals(1, rig.spawned.size)
    }

    @Test
    fun `the birth notification sees the consumed pregnancy before reentering simulation`() {
        val rig = Rig()
        val (dam, sire) = pair(rig)
        val module = rig.module()
        module.breed(dam, sire) { assertTrue(it) }
        rig.now = 60
        val turn = SimulationTurn(dam, Lod.FULL, 1)
        var notifications = 0
        val listener =
            object : org.bukkit.event.Listener {
                @org.bukkit.event.EventHandler
                fun after(event: AnimalBirthEvent) {
                    if (event.parents.dam == DAM && ++notifications == 1) {
                        module.onSimulate(turn)
                        rig.damPolicy = AnimalProfile("quiet")
                    }
                }
            }
        rig.server.pluginManager.registerEvents(listener, MockBukkit.createMockPlugin())
        module.onSimulate(turn)
        rig.damPolicy = AnimalProfile.LEGACY
        module.onSimulate(turn)
        assertEquals(1, notifications)
        assertEquals(1, rig.spawned.size)
        assertNull((rig.data[DAM] as BreedingState).pregnancy)
    }

    @Test
    fun `a successful spawn consumes the pregnancy even when its callback disables reproduction`() {
        val rig = Rig()
        val (dam, sire) = pair(rig)
        val module = rig.module()
        module.breed(dam, sire) { assertTrue(it) }
        rig.now = 60
        val turn = SimulationTurn(dam, Lod.FULL, 1)
        rig.duringSpawn = { rig.damPolicy = AnimalProfile("quiet") }
        module.onSimulate(turn)
        rig.damPolicy = AnimalProfile.LEGACY
        module.onSimulate(turn)
        assertEquals(1, rig.spawned.size)
        assertNull((rig.data[DAM] as BreedingState).pregnancy)
    }

    @Test
    fun `breeding permission is required until the pedigree check completes`() {
        val rig = Rig()
        rig.penalty = 0.5
        rig.pedigree = FakePedigree(0.0)
        val (dam, _) = pair(rig)
        val module = rig.module()
        val player = rig.server.addPlayer().apply { isSneaking = true }
        val permission = player.addAttachment(MockBukkit.createMockPlugin(), "manimals.breed", true)
        assertTrue(module.onInteract(dam, player, org.bukkit.inventory.ItemStack(Material.WHEAT)))
        permission.setPermission("manimals.breed", false)
        rig.queued.single().invoke()
        assertTrue(module.castrate(dam))
    }

    @Test
    @Tag("R-SIM-10")
    fun `kinship results cannot breed parents no longer owned by the callback region`() {
        val rig = Rig()
        rig.penalty = 0.5
        rig.pedigree = FakePedigree(0.0)
        val (dam, sire) = pair(rig)
        var result: Boolean? = null
        rig.module().breed(dam, sire) { result = it }
        rig.regions.local = false
        rig.queued.single().invoke()
        assertEquals(false, result)
    }

    @Test
    fun `a region closing while kinship is checked prevents conception`() {
        val rig = Rig()
        rig.penalty = 0.5
        rig.pedigree = FakePedigree(0.0)
        val (dam, sire) = pair(rig)
        var result: Boolean? = null
        rig.module().breed(dam, sire) { result = it }
        rig.guard = Guard(mutableSetOf(ProtectionFlags.BREED))
        rig.queued.forEach { it() }
        assertEquals(false, result)
    }

    @Test
    fun `the pedigree checks kinship before conception and records births`() {
        val rig = Rig()
        rig.penalty = 0.5
        val book = FakePedigree(0.0)
        rig.pedigree = book
        val (dam, sire) = pair(rig)
        val module = rig.module()
        var result: Boolean? = null
        module.breed(dam, sire) { result = it }
        rig.queued
            .toList()
            .also { rig.queued.clear() }
            .forEach { it() }
        assertEquals(true, result)
        rig.now = 50
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1))
        assertEquals(1, book.births.size)
    }

    @Test
    fun `full kinship, a failing database or a stale pairing deny conception`() {
        val rig = Rig()
        rig.penalty = 1.0
        val (dam, sire) = pair(rig)
        val module = rig.module()
        for (kinship in listOf(FakePedigree(1.0), FakePedigree(0.0, failure = true))) {
            rig.pedigree = kinship
            var result: Boolean? = null
            module.breed(dam, sire) { result = it }
            rig.queued
                .toList()
                .also { rig.queued.clear() }
                .forEach { it() }
            assertEquals(false, result)
        }
        rig.pedigree = FakePedigree(0.0)
        var stale: Boolean? = null
        module.breed(dam, sire) { stale = it }
        rig.animals
            .getValue(DAM)
            .second.location = Location(rig.world, 500.0, 100.0, 0.0)
        rig.queued
            .toList()
            .also { rig.queued.clear() }
            .forEach { it() }
        assertEquals(false, stale)
    }

    @Test
    fun `an addon can veto conception and birth and a failed spawn keeps the pregnancy`() {
        val rig = Rig()
        val (dam, sire) = pair(rig)
        val module = rig.module()
        val veto = Veto()
        val plugin = MockBukkit.createMockPlugin()
        rig.server.pluginManager.registerEvents(veto, plugin)
        module.breed(dam, sire) { assertFalse(it) }
        veto.breed = false
        module.breed(dam, sire) { assertTrue(it) }
        rig.now = 60
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1))
        assertTrue(rig.spawned.isEmpty())
        veto.birth = false
        rig.failSpawn = true
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1))
        assertTrue(rig.spawned.isEmpty())
        rig.failSpawn = false
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1))
        assertEquals(1, rig.spawned.size)
        // After birth the dam rests: no second birth.
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1))
        assertEquals(1, rig.spawned.size)
    }

    @Test
    fun `no genetics service means no conception and no birth`() {
        val rig = Rig()
        val (dam, sire) = pair(rig)
        val module = rig.module()
        rig.noGenetics = true
        module.breed(dam, sire) { assertFalse(it) }
        rig.noGenetics = false
        module.breed(dam, sire) { assertTrue(it) }
        rig.noGenetics = true
        rig.now = 60
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1))
        assertTrue(rig.spawned.isEmpty())
    }

    @Test
    fun `a broken data section blocks every reproduction action`() {
        val rig = Rig()
        val (dam, sire) = pair(rig)
        val module = rig.module()
        rig.broken = true
        module.breed(dam, sire) { assertFalse(it) }
        assertFalse(module.castrate(dam))
        assertNull(module.imprint(dam))
        assertEquals(1.0, module.hungerMultiplier(dam))
        module.onSimulate(SimulationTurn(dam, Lod.FULL, 1))
        module.onForget(dam)
    }

    @Test
    fun `a species with a season only breeds in it`() {
        val rig = Rig()
        rig.seasons = setOf("spring")
        var current: String? = "winter"
        rig.registries.seasonProviders.register(
            object : SeasonProvider {
                override val id = NamespacedId.of("calendar")

                override fun season(world: org.bukkit.World): String? = current

                override fun temperature(
                    world: org.bukkit.World,
                    location: Location,
                ): Double? = null
            },
        )
        val (dam, sire) = pair(rig)
        val module = rig.module()
        module.breed(dam, sire) { assertFalse(it) }
        current = "spring"
        module.breed(dam, sire) { assertTrue(it) }
    }

    @Test
    fun `configured hybrids breed into the hybrid species`() {
        val rig = Rig()
        val mare = rig.add(DAM, HORSE, 0.0)
        val hen = rig.add(SIRE, HEN, 1.0)
        val module = rig.module()
        module.breed(mare, hen) { assertTrue(it) }
        rig.now = 60
        module.onSimulate(SimulationTurn(mare, Lod.FULL, 1))
        assertEquals(listOf(MULE), rig.spawnedSpecies)
    }

    @Test
    fun `breeding requires both grants and castration requires management`() {
        val rig = Rig()
        val module = rig.module()
        val (dam, sire) = pair(rig)
        val plugin = MockBukkit.createMockPlugin()
        val player = rig.server.addPlayer().apply { isSneaking = true }
        player.addAttachment(plugin, "manimals.breed", true)
        val grants = mutableSetOf<UUID>()
        val ownership =
            dev.roxandi.manimals.modules.ownership
                .OwnershipModule(rig, plugin)
        rig.rights =
            object : dev.roxandi.manimals.api.Ownership by ownership {
                override fun can(
                    animal: Animal,
                    player: UUID,
                    right: String,
                ) = animal.id in grants && right == "breed"
            }
        val wheat = org.bukkit.inventory.ItemStack(Material.WHEAT)
        assertFalse(module.onInteract(dam, player, wheat))
        grants += dam.id
        assertFalse(module.onInteract(dam, player, wheat))
        grants += sire.id
        assertFalse(module.onInteract(sire, player, org.bukkit.inventory.ItemStack(Material.STICK)))
        assertTrue(module.onInteract(dam, player, wheat))
    }

    @Test
    fun `a sneaking breeder with the right item pairs or castrates`() {
        val rig = Rig()
        val (dam, sire) = pair(rig)
        val module = rig.module()
        val plugin = MockBukkit.createMockPlugin()
        val player = rig.server.addPlayer()
        val wheat = org.bukkit.inventory.ItemStack(Material.WHEAT)
        val stick = org.bukkit.inventory.ItemStack(Material.STICK)
        assertFalse(module.onInteract(dam, player, wheat))
        player.isSneaking = true
        assertFalse(module.onInteract(dam, player, wheat))
        player.addAttachment(plugin, "manimals.breed", true)
        assertFalse(module.onInteract(dam, player, org.bukkit.inventory.ItemStack(Material.DIAMOND)))
        assertTrue(module.onInteract(dam, player, wheat))
        assertFalse(module.onInteract(rig.add(UUID(8, 8), NamespacedId.of("cat"), 1.0), player, wheat))
        assertFalse(module.onInteract(sire, player, stick))
        player.addAttachment(plugin, "manimals.ownership.bypass", true)
        assertTrue(module.onInteract(sire, player, stick))
        assertFalse(module.onInteract(sire, player, stick))
    }

    @Test
    fun `pairing by item finds nobody when no suitable partner is near`() {
        val rig = Rig()
        val alone = rig.add(DAM, HORSE, 0.0)
        val module = rig.module()
        val player = rig.server.addPlayer().apply { isSneaking = true }
        player.addAttachment(MockBukkit.createMockPlugin(), "manimals.breed", true)
        assertFalse(module.onInteract(alone, player, org.bukkit.inventory.ItemStack(Material.WHEAT)))
    }
}

class FertileEggBranchesTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private fun lay(
        rig: Rig,
        module: ReproductionModule,
    ) {
        val hen = rig.add(DAM, HEN, 0.0)
        val rooster = rig.add(SIRE, HEN, 1.0)
        module.breed(hen, rooster) { assertTrue(it) }
        rig.now = 10
        module.onSimulate(SimulationTurn(hen, Lod.FULL, 1))
        module.onDisable()
        module.onEnable(
            object : ContentSnapshot {
                override val revision: Long = 2
            },
        )
    }

    private fun hatches(block: () -> Boolean): Boolean = block().also { MockBukkit.unmock() }

    private fun run(
        rig: Rig,
        rounds: Int = 4,
    ) {
        repeat(rounds) {
            rig.now += 100
            rig.queued
                .toList()
                .also { rig.queued.clear() }
                .forEach { it() }
        }
    }

    private fun eggs(rig: Rig) =
        rig.world.getEntitiesByClass(Item::class.java).filter {
            it.itemStack.type ==
                Material.EGG
        }

    private fun warm(
        station: String?,
        heat: Boolean = false,
        side: Boolean = false,
        brooding: Boolean = false,
    ): Pair<Rig, Boolean> {
        val rig = Rig()
        rig.incubation = rig.incubation.copy(needsWarmth = true, coldLimit = 30, clutch = 1, warmth = setOf(FIRE))
        rig.station = station?.let(NamespacedId::of)
        rig.brooding = brooding
        if (heat) rig.world.getBlockAt(0, 99, 0).type = Material.CAMPFIRE
        rig.world.loadChunk(0, 0)
        if (side) rig.world.getBlockAt(1, 99, 0).type = Material.CAMPFIRE
        val module = rig.module()
        lay(rig, module)
        run(rig)
        return rig to rig.spawned.isNotEmpty()
    }

    @Test
    fun `an egg needs a source of warmth`() {
        assertFalse(hatches { warm(null).second })
        assertFalse(hatches { warm("nest").second })
        assertTrue(hatches { warm("incubator").second })
        assertTrue(hatches { warm("nest", heat = true).second })
        assertTrue(hatches { warm("nest", side = true).second })
        assertTrue(hatches { warm(null, brooding = true).second })
    }

    @Test
    fun `a cold egg spoils and disappears`() {
        val (rig, hatched) = warm(null)
        assertFalse(hatched)
        assertTrue(eggs(rig).isEmpty())
    }

    @Test
    fun `previously laid eggs remain protected when incubation is disabled`() {
        val rig = Rig()
        rig.incubation = rig.incubation.copy(clutch = 1)
        val module = rig.module()
        lay(rig, module)
        val egg = eggs(rig).single().itemStack
        module.onDisable()
        dev.roxandi.manimals.modules.BuiltinModules
            .protectDisabled(rig, MockBukkit.createMockPlugin())
        val block = rig.world.getBlockAt(0, 99, 0)
        val event =
            org.bukkit.event.block
                .BlockDispenseEvent(block, egg, org.bukkit.util.Vector())
        rig.server.pluginManager.callEvent(event)
        assertTrue(event.isCancelled)
    }

    @Test
    fun `fertile eggs cannot be used by players or dispensers`() {
        val rig = Rig()
        rig.incubation = rig.incubation.copy(clutch = 1)
        val module = rig.module()
        lay(rig, module)
        val egg = eggs(rig).single().itemStack
        val player = rig.server.addPlayer()
        val click =
            org.bukkit.event.player.PlayerInteractEvent(
                player,
                org.bukkit.event.block.Action.RIGHT_CLICK_AIR,
                egg,
                null,
                org.bukkit.block.BlockFace.SELF,
            )
        rig.server.pluginManager.callEvent(click)
        assertTrue(click.useItemInHand() == org.bukkit.event.Event.Result.DENY)
        val plain =
            org.bukkit.event.player.PlayerInteractEvent(
                player,
                org.bukkit.event.block.Action.RIGHT_CLICK_AIR,
                org.bukkit.inventory.ItemStack(Material.EGG),
                null,
                org.bukkit.block.BlockFace.SELF,
            )
        rig.server.pluginManager.callEvent(plain)
        assertFalse(plain.useItemInHand() == org.bukkit.event.Event.Result.DENY)
        val left =
            org.bukkit.event.player.PlayerInteractEvent(
                player,
                org.bukkit.event.block.Action.LEFT_CLICK_AIR,
                egg,
                null,
                org.bukkit.block.BlockFace.SELF,
            )
        rig.server.pluginManager.callEvent(left)
        assertFalse(left.useItemInHand() == org.bukkit.event.Event.Result.DENY)
        val block = rig.world.getBlockAt(0, 99, 0)
        val dispense =
            org.bukkit.event.block
                .BlockDispenseEvent(block, egg, org.bukkit.util.Vector())
        rig.server.pluginManager.callEvent(dispense)
        assertTrue(dispense.isCancelled)
        val harmless =
            org.bukkit.event.block.BlockDispenseEvent(
                block,
                org.bukkit.inventory.ItemStack(Material.EGG),
                org.bukkit.util.Vector(),
            )
        rig.server.pluginManager.callEvent(harmless)
        assertFalse(harmless.isCancelled)
    }

    @Test
    @Tag("R-OWN-02")
    fun `an egg waits for the intended owner to have room before spawning`() {
        val rig = Rig()
        rig.incubation = rig.incubation.copy(clutch = 1)
        val player = rig.server.addPlayer()
        player.teleport(Location(rig.world, 1.0, 100.0, 0.0))
        var room = false
        rig.canImprint = { owner ->
            assertEquals(player.uniqueId, owner)
            assertTrue(rig.spawned.isEmpty())
            room
        }
        lay(rig, rig.module())
        run(rig)
        assertTrue(rig.spawned.isEmpty())
        assertEquals(1, eggs(rig).size)
        room = true
        run(rig)
        assertEquals(1, rig.spawned.size)
        assertTrue(eggs(rig).isEmpty())
    }

    @Test
    fun `an imprint without ownership needs no free owner slot`() {
        val rig = Rig()
        rig.imprinting = false
        rig.incubation = rig.incubation.copy(clutch = 1)
        rig.server.addPlayer().teleport(Location(rig.world, 1.0, 100.0, 0.0))
        rig.canImprint = { error("a wild hatchling has no owner") }
        lay(rig, rig.module())
        run(rig)
        assertEquals(1, rig.spawned.size)
    }

    @Test
    fun `a hatchling imprints on the nearest player when the species allows it`() {
        val rig = Rig()
        rig.incubation = rig.incubation.copy(clutch = 1)
        rig.server.addPlayer().teleport(Location(rig.world, 1.0, 100.0, 0.0))
        val module = rig.module()
        lay(rig, module)
        run(rig)
        assertEquals(1, rig.spawned.size)
        assertTrue(eggs(rig).isEmpty())
    }

    @Test
    fun `an egg of an unavailable item is not laid and the dam keeps laying`() {
        val rig = Rig()
        rig.incubation = rig.incubation.copy(egg = ItemRef("nowhere", "egg"))
        val module = rig.module()
        val hen = rig.add(DAM, HEN, 0.0)
        module.breed(hen, rig.add(SIRE, HEN, 1.0)) { assertTrue(it) }
        rig.now = 10
        module.onSimulate(SimulationTurn(hen, Lod.FULL, 1))
        assertTrue(eggs(rig).isEmpty())
    }

    @Test
    fun `an egg progresses in steps and survives a removed species`() {
        val rig = Rig()
        rig.incubation = rig.incubation.copy(clutch = 1)
        val module = rig.module()
        lay(rig, module)
        repeat(2) {
            rig.now += 30
            rig.queued
                .toList()
                .also { rig.queued.clear() }
                .forEach { it() }
        }
        assertTrue(rig.spawned.isEmpty())
        assertEquals(1, eggs(rig).size)
        rig.hideHen = true
        run(rig)
        assertTrue(rig.spawned.isEmpty())
        assertEquals(1, eggs(rig).size)
        rig.hideHen = false
        rig.brokenBirth = true
        run(rig, 1)
        assertEquals(1, eggs(rig).size)
    }

    @Test
    fun `an egg picked up from the ground stops ticking`() {
        val rig = Rig()
        rig.incubation = rig.incubation.copy(clutch = 1)
        val module = rig.module()
        lay(rig, module)
        eggs(rig).single().remove()
        run(rig)
        assertTrue(rig.spawned.isEmpty())
        assertTrue(rig.queued.isEmpty())
        module.onDisable()
    }
}
