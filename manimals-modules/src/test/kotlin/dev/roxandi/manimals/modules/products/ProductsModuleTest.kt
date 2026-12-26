package dev.roxandi.manimals.modules.products

import dev.roxandi.manimals.api.AgingSpec
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.ProductSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.api.providers.ItemRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

private val CHICKEN = NamespacedId.of("chicken")
private const val NEST = "nest"
private val EGG = ProductSpec(id = "egg", item = ItemRef("minecraft", "egg"), every = DAY_TICKS, station = NEST)
private val MILK =
    ProductSpec(id = "milk", item = ItemRef("minecraft", "milk_bucket"), cooldown = 100, tool = "minecraft:bucket")

/** One game day (`gd`) of ticks (R-TIME-01). */
private const val DAY_TICKS = 24_000L

/** A world without species: a product module that reads no aging of the content (R-LIFE-04). */
private object NoSpecies : Species {
    override fun get(id: NamespacedId): CompiledSpecies? = null

    override fun all(): Collection<CompiledSpecies> = emptyList()
}

/** A species of the test content: its products, its genes and the aging of R-LIFE-04. */
private class Content(
    private val aging: AgingSpec = AgingSpec(),
    private val products: Map<String, ProductSpec> = emptyMap(),
    private val genes: Map<String, GeneSpec> = mapOf("yield" to GeneSpec.Range(0.5, 1.5, 0.0, false)),
) : Species {
    override fun get(id: NamespacedId): CompiledSpecies? =
        if (id != CHICKEN) {
            null
        } else {
            CompiledSpecies(
                id = CHICKEN,
                name = null,
                body = BodySpec.Vanilla(org.bukkit.entity.EntityType.CHICKEN),
                movement = MovementClass.GROUND,
                stages = emptyList(),
                modules = emptyList(),
                animations = emptyMap(),
                animationFallback = emptyMap(),
                tags = emptySet(),
                genes = genes,
                personality = emptyMap(),
                breeds = emptyMap(),
                cosmeticSlots = emptyMap(),
                maxAttached = null,
                removedGoals = emptySet(),
                products = products,
                aging = aging,
            )
        }

    override fun all(): Collection<CompiledSpecies> = listOfNotNull(get(CHICKEN))
}

private class Chicken(
    override var profile: AnimalProfile = AnimalProfile.LEGACY,
    override val id: UUID = UUID.randomUUID(),
    override var stage: String? = null,
    override val geneNumbers: Map<String, Double> = mapOf("yield" to 1.5),
) : Animal {
    override val species: NamespacedId = CHICKEN
}

private class Control : AnimalControl {
    val saved = mutableMapOf<UUID, Any>()
    var readable = true

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> readData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
    ): T? {
        require(readable)
        return saved[animal.id] as T?
    }

    override fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ): Boolean {
        saved[animal.id] = value
        return true
    }

    var needs: Map<NamespacedId, Double> = emptyMap()
    val events = mutableListOf<Map<String, Any>>()
    val produced = mutableListOf<Pair<ProductSpec, Map<String, String>>>()

    override fun needs(animal: Animal): Map<NamespacedId, Double> = needs

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) {
        needs = values
    }

    override fun weight(animal: Animal): Double = 1.0

    override fun setWeight(
        animal: Animal,
        value: Double,
    ) = Unit

    override fun emit(
        animal: Animal,
        event: String,
        args: Map<String, Any>,
    ) {
        if (event == ProductsModule.EVENT) events += args
    }

    override fun farm(animal: Animal): String = "farm-1"

    override fun produce(
        animal: Animal,
        product: ProductSpec,
        data: Map<String, String>,
        player: org.bukkit.entity.Player?,
    ) {
        produced += product to data
    }

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) = Unit
}

private class Services(
    val control: Control,
    val species: Species = NoSpecies,
) : MAnimals {
    override fun animals(): Animals = error("not used")

    override fun species(): Species = species

    override fun spawner(): Spawner = error("not used")

    override fun modules(): Modules = error("not used")

    override fun control(): AnimalControl = control

    override fun texts(): Texts = error("not used")

    override fun card(): CardSettings = CardSettings()
}

private fun needs(value: Double): Map<NamespacedId, Double> =
    listOf("hunger", "thirst", "energy", "social", "comfort").associate { NamespacedId.of(it) to value }

private fun turn(
    animal: Animal,
    elapsed: Long,
): SimulationTurn = SimulationTurn(animal, Lod.FULL, elapsed)

/**
 * S-05 (a hen for a game day) and the cooldown of an action. The species are test content: the products of a species
 * come from the content, which does not fill them yet (TODO(Q-242)).
 */
@Tag("S-05")
class ProductsModuleTest {
    private fun module(
        control: Control,
        vararg products: ProductSpec,
    ): ProductsModule =
        ProductsModule(
            Services(control),
            specs = { if (it == CHICKEN) products.toList() else emptyList() },
            yieldOf = { 0.5 },
        )

    @Test
    fun `a hen lays an egg into the nest once a game day, with the quality of its needs`() {
        val control = Control().apply { needs = needs(100.0) }
        val hen = Chicken()
        val module = module(control, EGG)

        // Twenty-four turns of a thousand ticks: one game day, the needs are full all the time.
        repeat(24) { module.onSimulate(turn(hen, 1_000)) }

        assertEquals(1, control.events.size)
        assertEquals(mapOf<String, Any>("product" to "egg", "quality" to 5, "station" to NEST), control.events.single())
    }

    @Test
    fun `a hen with poor needs lays a lower quality egg`() {
        val control = Control().apply { needs = needs(40.0) }
        val hen = Chicken()
        val module = module(control, EGG)

        repeat(24) { module.onSimulate(turn(hen, 1_000)) }

        // 0.5*0.4 + 0.3*0.4 + 0.2*0.5 = 0.42 gives 1 + round(1.68) = 3.
        assertEquals(3, control.events.single()["quality"])
    }

    @Test
    fun `a catch-up over two days gives two eggs as the ticks would`() {
        val control = Control().apply { needs = needs(100.0) }
        val hen = Chicken()
        val module = module(control, EGG)

        module.onSimulate(turn(hen, 2 * DAY_TICKS))

        assertEquals(2, control.events.size)
    }

    @Test
    fun `a catch-up gives at most the products of one turn and drops the rest`() {
        val control = Control().apply { needs = needs(100.0) }
        val module =
            ProductsModule(
                Services(control),
                settings = ProductsSettings(perTurnMax = 3),
                specs = { if (it == CHICKEN) listOf(EGG) else emptyList() },
                yieldOf = { 0.5 },
            )

        module.onSimulate(turn(Chicken(), 10 * DAY_TICKS))

        assertEquals(3, control.events.size)
    }

    @Test
    @Tag("R-LIFE-04")
    fun `an old hen lays half as often as its species says`() {
        val control = Control().apply { needs = needs(100.0) }
        val module =
            ProductsModule(
                Services(control, Content(AgingSpec(productivity = 0.5))),
                specs = { if (it == CHICKEN) listOf(EGG) else emptyList() },
                yieldOf = { 0.5 },
            )
        val old = Chicken(stage = "old")

        module.onSimulate(turn(old, DAY_TICKS))
        assertEquals(0, control.events.size)

        module.onSimulate(turn(old, DAY_TICKS))
        assertEquals(1, control.events.size)
        // A hen that grows up gets the period of the content back, and the timer starts again.
        old.stage = "adult"
        module.onSimulate(turn(old, DAY_TICKS))
        assertEquals(2, control.events.size)
        module.onSimulate(turn(Chicken(stage = "adult"), DAY_TICKS))
        assertEquals(3, control.events.size)
    }

    @Test
    fun `the defaults read the products and the yield gene of the species`() {
        val control = Control().apply { needs = needs(100.0) }
        val module = ProductsModule(Services(control, Content(products = mapOf("egg" to EGG))))

        module.onSimulate(turn(Chicken(), DAY_TICKS))
        assertEquals(1, control.events.size)
        // The best yield of the species gives the best share of it.
        assertEquals(5, control.events.single()["quality"])

        // A hen without the gene, or of a species without the bounds, takes the fallback of the module.
        val other = Control().apply { needs = needs(100.0) }
        ProductsModule(Services(other, Content(products = mapOf("egg" to EGG))), specs = {
            if (it == CHICKEN) listOf(EGG) else emptyList()
        }).onSimulate(turn(Chicken(geneNumbers = emptyMap()), DAY_TICKS))
        assertEquals(1, other.events.size)

        val noBounds = Control().apply { needs = needs(100.0) }
        ProductsModule(Services(noBounds, Content(products = mapOf("egg" to EGG), genes = emptyMap())))
            .onSimulate(turn(Chicken(), DAY_TICKS))
        assertEquals(1, noBounds.events.size)

        val flat = Control().apply { needs = needs(100.0) }
        val bounds = mapOf("yield" to GeneSpec.Range(1.0, 1.0, 0.0, false))
        ProductsModule(Services(flat, Content(products = mapOf("egg" to EGG), genes = bounds)))
            .onSimulate(turn(Chicken(), DAY_TICKS))
        assertEquals(1, flat.events.size)
    }

    @Test
    fun `a hen that died is forgotten, and a hen that only unloaded keeps the half day it had`() {
        val control = Control().apply { needs = needs(100.0) }
        val kept = Chicken()
        val dead = Chicken()
        val module = module(control, EGG)

        module.onSimulate(turn(kept, DAY_TICKS / 2))
        module.onSimulate(turn(dead, DAY_TICKS / 2))
        module.onCheckpoint(kept)
        module.onDematerialize(kept)
        assertEquals(setOf(kept.id), control.saved.keys)
        module.onForget(dead)
        module(control, EGG).onSimulate(turn(kept, DAY_TICKS / 2))
        module.onSimulate(turn(dead, DAY_TICKS / 2))

        // The timer of the dead hen started again from nothing, the other one finished its day.
        assertEquals(1, control.events.size)
    }

    @Test
    fun `unknown saved progress cannot reset a cooldown or be overwritten on unload`() {
        val control = Control().apply { readable = false }
        val cow = Chicken()
        val module = module(control, MILK)
        assertNull(module.act(cow, MILK))
        module.onSimulate(turn(cow, 80))
        module.onCheckpoint(cow)
        module.onDematerialize(cow)
        assertTrue(control.saved.isEmpty())
    }

    @Test
    fun `unloading during milking cooldown keeps only the remaining time`() {
        val control = Control().apply { needs = needs(100.0) }
        val cow = Chicken()
        val module = module(control, MILK)
        assertEquals(5, module.act(cow, MILK))
        module.onSimulate(turn(cow, 80))
        module.onCheckpoint(cow)
        module.onDematerialize(cow)
        val restored = module(control, MILK)
        restored.onSimulate(turn(cow, 19))
        assertNull(restored.act(cow, MILK))
        restored.onSimulate(turn(cow, 1))
        assertEquals(5, restored.act(cow, MILK))
    }

    @Test
    fun `a species without products gives no events`() {
        val control = Control().apply { needs = needs(100.0) }
        val module = ProductsModule(Services(control), specs = { emptyList() })

        module.onSimulate(turn(Chicken(), DAY_TICKS))

        assertTrue(control.events.isEmpty())
    }

    @Test
    @Tag("R-PRD-03")
    fun `changing a cooldown counts time since the last action even when it used to be zero`() {
        val control = Control().apply { needs = needs(100.0) }
        val cow = Chicken()
        val free = MILK.copy(cooldown = 0)
        val module = module(control, free)
        assertEquals(5, module.act(cow, free))
        module.onSimulate(turn(cow, 40))
        assertNull(module.act(cow, MILK))
        module.onSimulate(turn(cow, 60))
        assertEquals(5, module.act(cow, MILK))
        module.onSimulate(turn(cow, 50))
        assertEquals(5, module.act(cow, MILK.copy(cooldown = 50)))
    }

    @Test
    fun `a disabled action cannot spend the cooldown of a dormant product`() {
        val cow = Chicken(profile = AnimalProfile("ambient"))
        val module = module(Control().apply { needs = needs(100.0) }, MILK)
        assertNull(module.act(cow, MILK))
        cow.profile = AnimalProfile.LEGACY
        assertEquals(5, module.act(cow, MILK))
    }

    @Test
    fun `milking gives a product once per cooldown`() {
        val control = Control().apply { needs = needs(100.0) }
        val cow = Chicken()
        val module = module(control, MILK)

        assertEquals(5, module.act(cow, MILK))
        assertNull(module.act(cow, MILK))
        module.onSimulate(turn(cow, 99))
        assertNull(module.act(cow, MILK))
        module.onSimulate(turn(cow, 1))
        assertEquals(5, module.act(cow, MILK))
    }

    @Test
    @Tag("R-PRD-04")
    fun `a product is given with the data of its animal`() {
        val control = Control().apply { needs = needs(100.0) }
        val module = module(control, EGG)

        val hen = Chicken()
        repeat(24) { module.onSimulate(turn(hen, 1_000)) }

        val (spec, data) = control.produced.single()
        assertEquals(EGG, spec)
        assertEquals("egg", data["product"])
        assertEquals("manimals:chicken", data["species"])
        assertEquals("5", data["quality"])
        assertEquals("farm-1", data["farm"])
    }

    @Test
    @Tag("R-PRD-03")
    fun `the yield gene raises the quality of a product`() {
        val control = Control().apply { needs = needs(60.0) }
        val low = ProductsModule(Services(control), specs = { listOf(MILK) }, yieldOf = { 0.0 })
        val high = ProductsModule(Services(control), specs = { listOf(MILK) }, yieldOf = { 1.0 })

        // 0.5*0.6 + 0.3*0.6 = 0.48 gives 3; with the full yield 0.68 gives 4.
        assertEquals(3, low.act(Chicken(), MILK))
        assertEquals(4, high.act(Chicken(), MILK))
    }
}
