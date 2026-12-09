package dev.roxandi.manimals.modules.products

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

private val CHICKEN = NamespacedId.of("chicken")
private const val NEST = "nest"
private val EGG = ProductSpec(id = "egg", everyTicks = DAY_TICKS, station = NEST)
private val MILK = ProductSpec(id = "milk", cooldownTicks = 100)

/** One game day (`gd`) of ticks (R-TIME-01). */
private const val DAY_TICKS = 24_000L

private class Chicken(
    override val id: UUID = UUID.randomUUID(),
) : Animal {
    override val species: NamespacedId = CHICKEN
}

private class Control : AnimalControl {
    var needs: Map<NamespacedId, Double> = emptyMap()
    val events = mutableListOf<Map<String, Any>>()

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

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) = Unit
}

private class Services(
    val control: Control,
) : MAnimals {
    override fun animals(): Animals = error("not used")

    override fun species(): Species = error("not used")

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
        ProductsModule(Services(control), specs = { if (it == CHICKEN) products.toList() else emptyList() })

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
    fun `a species without products gives no events`() {
        val control = Control().apply { needs = needs(100.0) }
        val module = ProductsModule(Services(control))

        module.onSimulate(turn(Chicken(), DAY_TICKS))

        assertTrue(control.events.isEmpty())
    }

    @Test
    fun `milking gives a product once per cooldown`() {
        val control = Control().apply { needs = needs(100.0) }
        val cow = Chicken()
        val module = module(control, MILK)

        assertEquals(5, module.act(cow, "milk"))
        assertNull(module.act(cow, "milk"))
        module.onSimulate(turn(cow, 99))
        assertNull(module.act(cow, "milk"))
        module.onSimulate(turn(cow, 1))
        assertEquals(5, module.act(cow, "milk"))
    }

    @Test
    fun `an action of a species without such a product gives nothing`() {
        val control = Control().apply { needs = needs(100.0) }
        val module = module(control, MILK)

        assertNull(module.act(Chicken(), "wool"))
    }
}
