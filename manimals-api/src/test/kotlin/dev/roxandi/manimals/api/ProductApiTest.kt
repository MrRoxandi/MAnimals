package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

private class Hen : Animal {
    override val id: UUID = UUID.randomUUID()
    override val species: NamespacedId = NamespacedId.of("chicken")
}

private class Bare : AnimalControl {
    override fun needs(animal: Animal): Map<NamespacedId, Double> = emptyMap()

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) = Unit

    override fun weight(animal: Animal): Double = 1.0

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
}

/** R-PRD-03: the product of a species and the defaults of what a module and an addon may leave out. */
class ProductApiTest {
    @Test
    @Tag("R-PRD-03")
    fun `a product is an item that comes by a timer or by a tool, once per cooldown`() {
        val egg = ProductSpec("egg", ItemRef("minecraft", "egg"), every = 24_000L, station = "nest")

        assertEquals(1..1, egg.amount)
        assertEquals(0L, egg.cooldown)
        assertNull(egg.tool)
        assertEquals(false, egg.consumeTool)
        assertEquals(egg, egg.copy())
    }

    @Test
    fun `a control that does not give products ignores them and has no farm`() {
        val control = Bare()
        val egg = ProductSpec("egg", ItemRef("minecraft", "egg"))

        control.produce(Hen(), egg, mapOf("quality" to "3"))

        assertEquals("", control.farm(Hen()))
        assertTrue(Hen().geneNumbers.isEmpty())
    }
}
