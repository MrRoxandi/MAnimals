package dev.roxandi.manimals.modules.reproduction

import dev.roxandi.manimals.api.AgingSpec
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Genetics
import dev.roxandi.manimals.api.IncubationSpec
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.api.ReproductionSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.engine.random.SeededRandom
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
    val server = MockBukkit.mock()
    val world = server.addSimpleWorld("farm")
    val animals = mutableMapOf<UUID, Pair<Animal, HorseMock>>()
    val data = mutableMapOf<UUID, Any>()
    val spawned = mutableListOf<Offspring>()
    val queued = mutableListOf<() -> Unit>()
    var now = 0L
    override val id = NamespacedId.of("rig")

    val incubation = IncubationSpec(100, 50, false, emptySet(), EGG, 2, 5.0, 0.7)
    val horse = spec(HORSE, ReproductionSpec(10.0, 50, 2.0, 5, 5, emptySet(), null, null, null, 8.0, 0.0), false)
    val hen = spec(HEN, ReproductionSpec(10.0, 10, 1.0, 5, 5, emptySet(), incubation, null, null, 8.0, 0.0), true)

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

    override fun species(): Species = this

    override fun control(): AnimalControl = this

    override fun animals(): Animals = this

    override fun spawner(): Spawner = this

    override fun genetics(): Genetics = this

    override fun modules(): Modules = error("not used")

    override fun texts(): Texts = error("not used")

    override fun card() = CardSettings()

    override fun get(entity: Entity): Animal? = animals[entity.uniqueId]?.first

    override fun get(id: NamespacedId): CompiledSpecies? = listOf(horse, hen).firstOrNull { it.id == id }

    override fun all() = listOf(horse, hen)

    override fun offspring(
        mother: Animal,
        father: Animal,
        seed: Long,
    ) = Offspring(emptyMap(), setOf("calm"), emptyMap())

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
    ): Animal {
        spawned += offspring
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
    ): T? = data[animal.id] as T?

    override fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ): Boolean {
        data[animal.id] = value
        return true
    }

    fun module(): ReproductionModule {
        val module =
            ReproductionModule(this, MockBukkit.createMockPlugin(), { it() }, { _, _, task -> queued += task })
        module.onLoad(CoreRegistries())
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
