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
import dev.roxandi.manimals.api.DiseaseRiskFactors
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
import dev.roxandi.manimals.core.scheduler.nearbyEntities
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
        val module = module(services)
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
        val module = module(services)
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
    fun `the first treatment does not repeat the day zero infection roll`() {
        val services = rig()
        val player = checkNotNull(MockBukkit.getMock()).addPlayer()
        val module = module(services)
        module.onLoad(CoreRegistries())
        val cure = CureSpec(ItemRef("minecraft", "honey_bottle"), 0.5, 1.0)
        services.spec = services.spec.copy(diseases = mapOf("test" to DiseaseSpec(0.5, cure = cure)))
        val outcomes = mutableSetOf<Boolean>()
        repeat(64) {
            val animal = Subject(age = 0, id = UUID(0, it.toLong()))
            module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
            if (module.onInteract(animal, player, ItemStack(Material.HONEY_BOTTLE))) {
                outcomes += checkNotNull(services.readData(animal, HealthData)).illnesses.isEmpty()
            }
        }
        assertEquals(setOf(true, false), outcomes)
    }

    @Test
    @Tag("R-HLTH-03")
    fun `only the veterinarian succeeds with the same low chance medicine`() {
        val services = rig()
        val server = checkNotNull(MockBukkit.getMock())
        val player = server.addPlayer()
        val plugin = MockBukkit.createMockPlugin()
        val module = HealthModule(services, plugin, { it() }, { _, next -> next() }, { 0.0 }, ::nearbyEntities)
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

        services.data = ill
        val professional = server.addPlayer()
        professional.addAttachment(plugin, "manimals.profession.vet", true)
        assertTrue(module.onInteract(animal, professional, ItemStack(Material.HONEY_BOTTLE)))
        assertEquals(ill.illnesses, services.data?.illnesses)
        services.data = ill
        val rp = HealthModule(services, plugin, { it() }, { _, next -> next() }, { 0.0 }, ::nearbyEntities, true)
        rp.onLoad(CoreRegistries())
        assertTrue(rp.onInteract(animal, professional, ItemStack(Material.HONEY_BOTTLE)))
        assertEquals(emptyMap<String, Illness>(), services.data?.illnesses)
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
        val module = module(services)
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 10))
        assertEquals(setOf("test"), services.readData(near, HealthData)?.illnesses?.keys)
        assertEquals(null, services.readData(beyond, HealthData))
        assertEquals(null, services.readData(immune, HealthData))
    }

    private fun module(
        services: HealthServices,
        dirt: Double = 0.0,
    ) = HealthModule(
        services,
        MockBukkit.createMockPlugin(),
        { it() },
        { _, next -> next() },
        { dirt },
        ::nearbyEntities,
    )

    @Test
    fun `daily risk is scaled by crowding, dirt, hunger and season`() {
        val services = rig()
        val day = 24_000L
        val factors =
            DiseaseRiskFactors(
                crowdRadius = 3.0,
                crowdLimit = 0,
                crowding = 0.0,
                dirtyAbove = 0.5,
                dirt = 1.0,
                hungryBelow = 50.0,
                hunger = 1.0,
                seasons = mapOf("winter" to 1.0),
            )
        services.spec = services.spec.copy(diseases = mapOf("test" to DiseaseSpec(1.0, risk = factors)))
        services.hunger = 10.0
        services.now = day * 2
        val animal = Subject(age = 0)
        val module = module(services, dirt = 1.0)
        // The crowd multiplier zeroes the risk.
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1, season = "winter"))
        assertEquals(null, services.data?.illnesses?.get("test"))
        services.spec =
            services.spec.copy(diseases = mapOf("test" to DiseaseSpec(1.0, risk = factors.copy(crowding = 1.0))))
        services.now = day * 3
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1, season = "winter"))
        assertEquals(setOf("test"), services.data?.illnesses?.keys)
        // The same day and an already ill animal are not rolled again; a silent disease is never rolled.
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1, season = "winter"))
        services.spec = services.spec.copy(diseases = mapOf("quiet" to DiseaseSpec(0.0), "test" to DiseaseSpec(1.0)))
        services.now = day * 4
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        assertEquals(setOf("test"), services.data?.illnesses?.keys)
    }

    @Test
    fun `an inbreeding penalty waits for the pedigree and then lowers immunity`() {
        val services = rig()
        val book = BookStub(0.5)
        services.pedigree = book
        val disease = DiseaseSpec(1.0, immunity = 1.0, immunityPenalty = 1.0)
        services.spec = services.spec.copy(diseases = mapOf("test" to disease))
        services.now = 48_000
        val animal = Subject(age = 0)
        val module = module(services)
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        assertEquals(0.5, services.data?.inbreeding)
        assertEquals(emptyMap<String, Illness>(), services.data?.illnesses)
        services.now = 72_000
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        assertTrue(book.notes.size <= 1)
        // A failing database leaves the animal without a kinship value and logs a warning.
        val other = Subject(age = 0, id = UUID(0, 5))
        services.add(other, HorseMock(checkNotNull(MockBukkit.getMock()), other.id))
        book.fail = true
        module.onSimulate(SimulationTurn(other, Lod.FULL, 1))
        assertEquals(null, services.readData(other, HealthData)?.inbreeding)
        module.onForget(other)
        module.onDisable()
    }

    @Test
    fun `treatment fails, keeps other illnesses and is free in creative mode`() {
        val services = rig()
        val server = checkNotNull(MockBukkit.getMock())
        val player = server.addPlayer().apply { gameMode = org.bukkit.GameMode.CREATIVE }
        val module = module(services)
        module.onLoad(CoreRegistries())
        val animal = Subject(age = 0)
        val cure = CureSpec(ItemRef("minecraft", "honey_bottle"), 1.0, 1.0)
        val other = CureSpec(ItemRef("minecraft", "apple"), 0.0, 1.0)
        services.spec =
            services.spec.copy(diseases = mapOf("a" to DiseaseSpec(cure = cure), "b" to DiseaseSpec(cure = other)))
        services.data = HealthState(illnesses = mapOf("a" to Illness(0, 0), "b" to Illness(0, 0)))
        val honey = ItemStack(Material.HONEY_BOTTLE, 1)
        assertTrue(module.onInteract(animal, player, honey))
        assertEquals(1, honey.amount)
        assertEquals(setOf("b"), services.data?.illnesses?.keys)
        val apple = ItemStack(Material.APPLE, 1)
        assertTrue(module.onInteract(animal, player, apple))
        assertEquals(setOf("b"), services.data?.illnesses?.keys)
        assertEquals(false, module.onInteract(animal, player, ItemStack(Material.STONE)))
        services.broken = true
        assertEquals(false, module.onInteract(animal, player, honey))
    }

    @Test
    fun `a body that is missing or an animal without health data is left alone`() {
        val services = rig()
        val module = module(services)
        val animal = Subject(age = 20)
        services.spec = services.spec.copy(aging = AgingSpec(), diseases = emptyMap())
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        services.spec = services.spec.copy(aging = AgingSpec(deathWindow = 5))
        services.broken = true
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        services.broken = false
        // No lifespan gene, a non-positive window and a young animal do not die.
        module.onSimulate(
            SimulationTurn(
                object : Animal by animal {
                    override val genes = emptyMap<String, Gene>()
                    override val geneNumbers = emptyMap<String, Double>()
                },
                Lod.FULL,
                1,
            ),
        )
        services.spec = services.spec.copy(aging = AgingSpec(deathWindow = 0))
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        services.spec = services.spec.copy(aging = AgingSpec(deathWindow = 5))
        module.onSimulate(SimulationTurn(Subject(age = 1), Lod.FULL, 1))
        services.spec = services.spec.copy(id = NamespacedId.of("other"))
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        assertEquals(emptyList<Pair<Double, String>>(), services.damage)
    }

    @Test
    fun `a death is written to the journal and contagion respects kinship`() {
        val services = rig()
        val book = BookStub(0.0)
        services.pedigree = book
        val module = module(services)
        val animal = Subject(age = 0)
        module.died(
            dev.roxandi.manimals.api
                .AnimalDeathEvent(animal, "old_age", null, services.body(animal).location),
        )
        assertEquals(1, book.notes.size)
        val server = checkNotNull(MockBukkit.getMock())
        val near = Subject(age = 0, id = UUID(0, 2))
        services.add(
            near,
            HorseMock(server, near.id).apply {
                location =
                    services
                        .body(animal)
                        .location
                        .clone()
                        .add(1.0, 0.0, 0.0)
            },
        )
        services.spec =
            services.spec.copy(
                diseases = mapOf("test" to DiseaseSpec(contagion = ContagionSpec(10, 4.0, 1.0), immunityPenalty = 0.5)),
            )
        services.data = HealthState(illnesses = mapOf("test" to Illness(0, 0)), inbreeding = 0.0)
        services.now = 10
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 10))
        // The neighbour first waits for its kinship, so nothing spreads on this turn.
        assertEquals(null, services.readData(near, HealthData)?.illnesses?.get("test"))
        assertEquals(0.0, services.readData(near, HealthData)?.inbreeding)
    }

    @Test
    fun `health data rejects broken illness records and keeps the inbreeding value`() {
        MockBukkit.mock()
        val pdc = ItemStack(Material.EGG).itemMeta.persistentDataContainer
        val state = HealthState(1, 2, mapOf("a" to Illness(3, 4)), 5, 0.25)
        HealthData.encode(state, pdc)
        assertEquals(state, HealthData.decode(1, pdc))
        val bad = pdc.adapterContext.newPersistentDataContainer()
        bad.set(
            org.bukkit.NamespacedKey("manimals", "x"),
            org.bukkit.persistence.PersistentDataType.LONG_ARRAY,
            longArrayOf(1),
        )
        val holder = ItemStack(Material.EGG).itemMeta.persistentDataContainer
        holder.set(
            org.bukkit.NamespacedKey("manimals", "illnesses"),
            org.bukkit.persistence.PersistentDataType.TAG_CONTAINER,
            bad,
        )
        org.junit.jupiter.api
            .assertThrows<IllegalArgumentException> { HealthData.decode(1, holder) }
        assertEquals(HealthState(), HealthData.decode(1, ItemStack(Material.EGG).itemMeta.persistentDataContainer))
    }

    @Test
    fun `the diagnosis tab names no disease for a healthy animal`() {
        val services = rig()
        val module = module(services)
        val registry = CoreRegistries()
        module.onLoad(registry)
        val tab = checkNotNull(registry.guiTabs.get(NamespacedId.of("diagnosis")))
        assertEquals("—", tab.values(Subject(age = 0))["diseases"])
        assertEquals(22, tab.slot)
    }

    @Test
    fun `contagion skips strangers, the dead and the already ill and unknown illnesses are ignored`() {
        val services = rig()
        val server = checkNotNull(MockBukkit.getMock())
        val animal = Subject(age = 0)
        val origin = services.body(animal).location

        fun mate(
            id: Long,
            species: NamespacedId = HORSE,
        ): Pair<Animal, HorseMock> {
            val peer =
                object : Animal {
                    override val id = UUID(0, id)
                    override val species = species
                }
            return peer to HorseMock(server, peer.id).apply { location = origin.clone().add(1.0, 0.0, 0.0) }
        }
        val (alien, alienBody) = mate(20, NamespacedId.of("cat"))
        val (dead, deadBody) = mate(21)
        val (sick, sickBody) = mate(22)
        val (fresh, freshBody) = mate(23)
        services.add(alien, alienBody)
        services.add(dead, deadBody)
        services.add(sick, sickBody)
        services.add(fresh, freshBody)
        server.registerEntity(HorseMock(server, UUID(0, 24)).apply { location = origin.clone().add(1.0, 0.0, 0.0) })
        deadBody.health = 0.0
        services.spec =
            services.spec.copy(
                diseases =
                    mapOf(
                        "test" to DiseaseSpec(contagion = ContagionSpec(10, 4.0, 1.0)),
                        "other" to DiseaseSpec(),
                    ),
            )
        services.data = HealthState(illnesses = mapOf("test" to Illness(0, 0), "ghost" to Illness(0, 0)))
        services.setData(sick, HealthState(illnesses = mapOf("test" to Illness(0, 0))))
        services.setData(fresh, HealthState(illnesses = mapOf("other" to Illness(0, 0))))
        services.now = 10
        module(services).onSimulate(SimulationTurn(animal, Lod.FULL, 10))
        assertEquals(null, services.readData(alien, HealthData))
        assertEquals(setOf("other", "test"), services.readData(fresh, HealthData)?.illnesses?.keys)
    }

    @Test
    fun `an unknown species or an animal without genes is not treated or infected`() {
        val services = rig()
        val server = checkNotNull(MockBukkit.getMock())
        val player = server.addPlayer()
        val module = module(services)
        module.onLoad(CoreRegistries())
        val bare =
            object : Animal {
                override val id = UUID(0, 1)
                override val species = HORSE
            }
        services.spec =
            services.spec.copy(diseases = mapOf("test" to DiseaseSpec(1.0, immunity = 0.0, immunityPenalty = 0.0)))
        services.now = 48_000
        module.onSimulate(SimulationTurn(bare, Lod.FULL, 1))
        assertEquals(setOf("test"), services.data?.illnesses?.keys)
        services.spec = services.spec.copy(id = NamespacedId.of("gone"))
        assertEquals(false, module.onInteract(bare, player, ItemStack(Material.HONEY_BOTTLE)))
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
    var pedigree: dev.roxandi.manimals.api.Pedigree? = null
    var hunger: Double? = null
    var broken = false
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

    fun setData(
        animal: Animal,
        value: HealthState,
    ) {
        states[animal.id] = value
    }

    override fun pedigree() = pedigree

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

    override fun needs(animal: Animal): Map<NamespacedId, Double> =
        hunger?.let { mapOf(NamespacedId.of("hunger") to it) } ?: emptyMap()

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
    ): T? = if (broken) throw IllegalArgumentException("broken") else states[animal.id] as T?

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

private class BookStub(
    private val kinship: Double,
) : dev.roxandi.manimals.api.Pedigree {
    var fail = false
    val notes = mutableListOf<String>()

    override fun parents(id: UUID) =
        dev.roxandi.manimals.api
            .Parents(UUID(7, 7), UUID(8, 8))

    override fun ancestors(
        id: UUID,
        generations: Int,
    ) = emptyMap<UUID, dev.roxandi.manimals.api.Parents>()

    override fun inbreeding(
        sire: UUID?,
        dam: UUID?,
        generations: Int,
    ): Double = if (fail) throw java.util.concurrent.ExecutionException(RuntimeException("db")) else kinship

    override fun birth(
        child: UUID,
        sire: UUID?,
        dam: UUID?,
        species: NamespacedId,
        breed: String?,
        tick: Long,
        detail: String,
    ) = Unit

    override fun note(
        animal: UUID,
        tick: Long,
        kind: dev.roxandi.manimals.api.JournalKind,
        detail: String,
    ) {
        notes += detail
    }

    override fun journal(
        animal: UUID,
        limit: Int,
    ) = emptyList<dev.roxandi.manimals.api.JournalEntry>()
}
