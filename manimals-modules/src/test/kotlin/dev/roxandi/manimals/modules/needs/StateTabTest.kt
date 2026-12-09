package dev.roxandi.manimals.modules.needs

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.UUID

private val HUNGER = NamespacedId.of("hunger")
private val THIRST = NamespacedId.of("thirst")

private class TabAnimal(
    override val needs: Map<NamespacedId, Double>,
    override val weight: Double = 0.64,
) : Animal {
    override val id: UUID = UUID.randomUUID()
    override val species: NamespacedId = NamespacedId.of("cow")
}

private class TabControl(
    private val animal: TabAnimal,
    private val health: Double = 0.5,
    private val mood: String = "fear",
) : AnimalControl {
    override fun needs(animal: Animal): Map<NamespacedId, Double> = animal.needs

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) = Unit

    override fun weight(animal: Animal): Double = animal.weight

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

    override fun health(animal: Animal): Double = health

    override fun mood(animal: Animal): String = mood
}

private class TabServices(
    private val control: AnimalControl,
) : MAnimals {
    override fun animals(): Animals = error("not used")

    override fun species(): Species = error("not used")

    override fun spawner(): Spawner = error("not used")

    override fun modules(): Modules = error("not used")

    override fun control(): AnimalControl = control

    override fun texts(): Texts =
        object : Texts {
            override fun line(
                key: String,
                player: Player?,
                values: Map<String, String>,
            ): String = if (key == "gui.card.none") "-" else key
        }

    override fun card(): CardSettings = CardSettings()
}

class StateTabTest {
    @Test
    fun `the tab has a lang key for each need and for the weight, the health and the mood`() {
        val tab = StateTab(TabServices(TabControl(TabAnimal(emptyMap()))))

        assertEquals(
            listOf(
                "gui.card.need.hunger",
                "gui.card.need.thirst",
                "gui.card.need.energy",
                "gui.card.need.social",
                "gui.card.need.comfort",
                "gui.card.weight",
                "gui.card.health",
                "gui.card.mood",
            ),
            tab.lines,
        )
        assertEquals("manimals.card.state", tab.permission)
    }

    @Test
    fun `the values of the tab are the needs, the weight, the health and the mood of the animal`() {
        val animal = TabAnimal(mapOf(HUNGER to 80.4, THIRST to 12.0))
        val values = StateTab(TabServices(TabControl(animal, health = 0.5, mood = "fear"))).values(animal)

        assertEquals("80", values["hunger"])
        assertEquals("12", values["thirst"])
        assertEquals("64", values["weight"])
        assertEquals("50", values["health"])
        assertEquals("fear", values["mood"])
    }

    @Test
    fun `a need the species does not track is the none text`() {
        val animal = TabAnimal(mapOf(HUNGER to 50.0))

        val values = StateTab(TabServices(TabControl(animal))).values(animal)

        assertEquals("50", values["hunger"])
        assertEquals("-", values["thirst"])
        assertEquals("-", values["comfort"])
    }
}
