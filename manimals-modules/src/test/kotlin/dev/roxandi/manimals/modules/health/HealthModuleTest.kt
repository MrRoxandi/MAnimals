package dev.roxandi.manimals.modules.health

import dev.roxandi.manimals.api.AgingSpec
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContagionSpec
import dev.roxandi.manimals.api.CureSpec
import dev.roxandi.manimals.api.DiseaseSpec
import dev.roxandi.manimals.api.DiseaseSymptoms
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.engine.random.SeededRandom
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

class HealthModuleTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    @Test
    @Tag("R-LIFE-05")
    fun `old age includes the unloaded period without killing an animal while it binds`() {
        val services = rig()
        val animal = Subject(age = 9)
        val module = HealthModule(services, MockBukkit.createMockPlugin(), { it() }, { _, next -> next() }, { 0.0 })
        module.onSimulate(SimulationTurn(animal, Lod.SLEEPING, 8, catchUp = true))
        assertEquals(8L, services.data?.unloadedAge)
        assertEquals(emptyList<Pair<Double, String>>(), services.damage)
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        assertEquals("old_age", services.damage.single().second)
    }

    @Test
    @Tag("R-HLTH-01")
    fun `a daily infection starts sickness and damages the animal only when symptoms are due`() {
        val services = rig()
        services.spec =
            services.spec.copy(diseases = mapOf("test" to DiseaseSpec(1.0, symptoms = DiseaseSymptoms(10, 1.0))))
        val animal = Subject(age = 0)
        val turn = SimulationTurn(animal, Lod.FULL, 1)
        val module = HealthModule(services, MockBukkit.createMockPlugin(), { it() }, { _, next -> next() }, { 0.0 })
        module.onSimulate(turn)
        assertEquals(listOf("sick"), services.signals)
        assertEquals(setOf("test"), services.data?.illnesses?.keys)
        services.now = 9
        module.onSimulate(turn)
        assertEquals(emptyList<Pair<Double, String>>(), services.damage)
        services.now = 10
        module.onSimulate(turn)
        assertEquals(listOf(1.0 to "disease:test"), services.damage)
    }

    @Test
    fun `a relapse or restart retains symptom clocks and previous treatments`() {
        MockBukkit.mock()
        val data = HealthState(20, 1, mapOf("test" to Illness(8, 9)), 3, 0.25)
        val pdc = ItemStack(Material.EGG).itemMeta.persistentDataContainer
        HealthData.encode(data, pdc)
        assertEquals(data, HealthData.decode(1, pdc))
    }

    @Test
    @Tag("R-HLTH-03")
    fun `only the veterinarian succeeds with the same low chance medicine`() {
        val services = rig()
        val server = checkNotNull(MockBukkit.getMock())
        val player = server.addPlayer()
        val plugin = MockBukkit.createMockPlugin()
        val module = HealthModule(services, plugin, { it() }, { _, next -> next() }, { 0.0 })
        val registry = CoreRegistries()
        module.onLoad(registry)
        val animal = Subject(age = 0)
        val roll = SeededRandom(animal.id.leastSignificantBits).stream("test".hashCode().toLong()).nextDouble()
        val cure = CureSpec(ItemRef("minecraft", "honey_bottle"), roll / 2, 4.0)
        services.spec = services.spec.copy(diseases = mapOf("test" to DiseaseSpec(cure = cure)))
        val ill = HealthState(illnesses = mapOf("test" to Illness(0, 0)))
        services.data = ill
        val medicine = ItemStack(Material.HONEY_BOTTLE, 2)
        assertTrue(module.onInteract(animal, player, medicine))
        assertEquals(1, medicine.amount)
        assertEquals(ill.illnesses, services.data?.illnesses)
        val diagnosis = checkNotNull(registry.guiTabs.get(NamespacedId.of("diagnosis")))
        assertEquals("manimals.vet", diagnosis.permission)
        assertEquals("test", diagnosis.values(animal)["diseases"])

        services.data = ill
        player.addAttachment(plugin, "manimals.vet", true)
        assertTrue(module.onInteract(animal, player, medicine))
        assertEquals(0, medicine.amount)
        assertEquals(emptyMap<String, Illness>(), services.data?.illnesses)
        assertEquals(listOf("cured"), services.signals)
    }

    @Test
    @Tag("R-HLTH-02")
    fun `a sick animal only transmits to a susceptible animal within the spherical radius`() {
        val services = rig()
        val server = checkNotNull(MockBukkit.getMock())
        val animal = Subject(age = 0)
        val origin = services.body(animal).location
        val near = Subject(age = 0, id = UUID(0, 2))
        val beyond = Subject(age = 0, id = UUID(0, 3))
        val immune = Subject(age = 0, id = UUID(0, 4), immunity = 1.0)
        services.add(near, HorseMock(server, near.id).apply { location = origin.clone().add(3.0, 0.0, 0.0) })
        services.add(beyond, HorseMock(server, beyond.id).apply { location = origin.clone().add(3.5, 0.0, 3.5) })
        services.add(immune, HorseMock(server, immune.id).apply { location = origin.clone().add(2.0, 0.0, 0.0) })
        val disease = DiseaseSpec(contagion = ContagionSpec(10, 4.0, 1.0))
        services.spec = services.spec.copy(diseases = mapOf("test" to disease))
        services.data = HealthState(illnesses = mapOf("test" to Illness(0, 0)))
        services.now = 10
        val module = HealthModule(services, MockBukkit.createMockPlugin(), { it() }, { _, next -> next() }, { 0.0 })
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 10))
        assertEquals(setOf("test"), services.readData(near, HealthData)?.illnesses?.keys)
        assertEquals(null, services.readData(beyond, HealthData))
        assertEquals(null, services.readData(immune, HealthData))
    }

    private fun rig(): HealthServices {
        val server = MockBukkit.mock()
        val world = server.addSimpleWorld("farm")
        val horse = HorseMock(server, UUID(0, 1))
        horse.location = Location(world, 0.0, 100.0, 0.0)
        return HealthServices(horse)
    }
}

private val HORSE = NamespacedId.of("horse")

private class Subject(
    age: Long,
    override val id: UUID = PRIMARY,
    immunity: Double = 0.0,
) : Animal {
    override val species = HORSE
    override val livedTicks = age
    override val genes = mapOf("lifespan" to Gene.Number(10.0), "immunity" to Gene.Number(immunity))
}

private val PRIMARY = UUID(0, 1)

private class HealthServices(
    private val horse: Mob,
) : MAnimals,
    AnimalControl,
    Species,
    Animals {
    val damage = mutableListOf<Pair<Double, String>>()
    val signals = mutableListOf<String>()
    private val animals = mutableMapOf<UUID, Pair<Animal, HorseMock>>()
    private val states = mutableMapOf<UUID, HealthState?>()
    var data: HealthState?
        get() = states[PRIMARY]
        set(value) {
            states[PRIMARY] = value
        }
    var now: Long = 0
    var spec =
        CompiledSpecies(
            id = HORSE,
            name = "Horse",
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
            aging = AgingSpec(deathWindow = 5),
        )

    override fun gameTick() = now

    override fun species(): Species = this

    override fun control(): AnimalControl = this

    override fun animals(): Animals = this

    fun add(
        animal: Animal,
        body: HorseMock,
    ) {
        checkNotNull(MockBukkit.getMock()).registerEntity(body)
        animals[body.uniqueId] = animal to body
    }

    override fun get(entity: Entity): Animal? = animals[entity.uniqueId]?.first

    override fun spawner() = error("not used")

    override fun modules() = error("not used")

    override fun texts(): Texts =
        object : Texts {
            override fun line(
                key: String,
                player: Player?,
                values: Map<String, String>,
            ): String = key
        }

    override fun card() = CardSettings()

    override fun get(id: NamespacedId): CompiledSpecies? = spec.takeIf { it.id == id }

    override fun all() = listOf(spec)

    override fun body(animal: Animal): Mob = animals[animal.id]?.second ?: horse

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

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> readData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
    ): T? = states[animal.id] as T?

    override fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ): Boolean {
        states[animal.id] = value as HealthState
        return true
    }

    override fun emit(
        animal: Animal,
        event: String,
        args: Map<String, Any>,
    ) {
        signals += args.getValue("name").toString()
    }

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) {
        damage += amount to cause
    }
}
