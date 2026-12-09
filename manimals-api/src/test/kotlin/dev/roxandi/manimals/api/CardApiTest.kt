package dev.roxandi.manimals.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

private class CardAnimal : Animal {
    override val id: UUID = UUID.randomUUID()
    override val species: NamespacedId = NamespacedId.of("cow")
}

private class QuietControl : AnimalControl {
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

private class PlainTab : GuiTab {
    override val id: NamespacedId = NamespacedId.of("plain")
    override val slot: Int = 1
    override val icon: String = "minecraft:paper"
    override val title: String = "tab.plain"
    override val lines: List<String> = emptyList()

    override fun values(animal: Animal): Map<String, String> = emptyMap()
}

/** The defaults the card of P2-08 adds to the API, so an addon keeps working without them. */
class CardApiTest {
    @Test
    fun `a tab is open to everyone unless it names a permission`() {
        assertNull(PlainTab().permission)
    }

    @Test
    fun `a control without health and mood answers with the calm defaults`() {
        val control = QuietControl()
        val animal = CardAnimal()

        assertEquals(1.0, control.health(animal), 0.0)
        assertEquals(CALM, control.mood(animal))
    }

    @Test
    fun `the card, the nameplate and their radius are on by default`() {
        val settings = CardSettings()

        assertEquals(true, settings.gui)
        assertEquals(true, settings.tags)
        assertEquals(5.0, settings.tagRadius, 0.0)
    }
}
