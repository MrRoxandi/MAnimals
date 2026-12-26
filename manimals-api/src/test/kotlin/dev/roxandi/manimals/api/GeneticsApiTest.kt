package dev.roxandi.manimals.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

private class TestAnimal(
    override val genes: Map<String, Gene>,
) : Animal {
    override val id: UUID = UUID(1, 2)
    override val species: NamespacedId = NamespacedId.of("test")
}

private class TestServices : MAnimals {
    override fun animals(): Animals = error("not used")

    override fun species(): Species = error("not used")

    override fun spawner(): Spawner = error("not used")

    override fun modules(): Modules = error("not used")

    override fun control(): AnimalControl = error("not used")

    override fun texts(): Texts = error("not used")

    override fun card(): CardSettings = error("not used")
}

class GeneticsApiTest {
    private val speed = Gene.Number(0.24)
    private val color = Gene.Alleles("W", "s")
    private val animal = TestAnimal(mapOf("speed" to speed, "color" to color))

    @Test
    fun `the number genes of an animal are the number values`() {
        assertEquals(mapOf("speed" to 0.24), animal.geneNumbers)
        assertEquals(mapOf("speed" to speed, "color" to color), animal.genes)
        assertEquals("s", color.second)
    }

    @Test
    fun `an animal without a breed, a character or traits takes the defaults`() {
        assertEquals(null, TestServices().homes())
        assertEquals(null, animal.breed)
        assertEquals(emptyMap<String, Double>(), animal.personality)
        assertEquals(emptySet<String>(), animal.traits)
        assertEquals(emptyMap<NamespacedId, Double>(), animal.needs)
        assertEquals(1.0, animal.weight)
        assertEquals(null, animal.stage)
        assertEquals(emptyMap<String, Gene>(), TestAnimal(emptyMap()).genes)
        assertTrue(TestAnimal(emptyMap()).geneNumbers.isEmpty())
    }

    @Test
    fun `a trait is a name and a chance`() {
        val trait = TraitSpec("fast", 0.1)
        assertEquals(false, trait.active)
        assertEquals(0.0, trait.cost)
        assertEquals(0L, trait.cooldown)
        val dash = trait.copy(active = true, cost = 30.0, cooldown = 400L)
        assertEquals(TraitSpec("fast", 0.1, true, 30.0, 400L), dash)

        assertEquals("fast", trait.id)
        assertEquals(0.1, trait.chance)
        assertEquals(trait, TraitSpec("fast", 0.1))
        assertNotEquals(trait, trait.copy(chance = 0.2))
        val (id, chance) = trait
        assertEquals("fast", id)
        assertEquals(0.1, chance)
    }

    @Test
    fun `an entry without a priority is zero`() {
        val entry =
            object : RegistryEntry {
                override val id: NamespacedId = NamespacedId.of("test")
            }

        assertEquals(0, entry.priority)
    }

    @Test
    fun `services without the genetics module have no genetics`() {
        assertEquals(null, TestServices().genetics())
        assertEquals(null, TestServices().profiles())
    }

    @Test
    fun `services without a database have no pedigree`() {
        assertEquals(null, TestServices().pedigree())
    }

    @Test
    fun `a module takes its defaults`() {
        val module =
            object : AnimalModule {
                override val id: NamespacedId = NamespacedId.of("test")
            }
        val snapshot =
            object : ContentSnapshot {
                override val revision: Long = 1
            }

        assertTrue(module.requires.isEmpty())
        assertTrue(module.replaces.isEmpty())
        module.onEnable(snapshot)
        module.onReload(snapshot)
        module.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        module.onForget(animal)
        module.onDisable()
    }

    @Test
    fun `a newborn carries its genes, traits and character`() {
        val child = Offspring(animal.genes, setOf("fast"), mapOf("bravery" to 0.5))

        assertEquals(animal.genes, child.genes)
        assertEquals(setOf("fast"), child.traits)
        assertEquals(mapOf("bravery" to 0.5), child.personality)
        assertEquals(child, Offspring(animal.genes, setOf("fast"), mapOf("bravery" to 0.5)))
        assertEquals(child.hashCode(), Offspring(animal.genes, setOf("fast"), mapOf("bravery" to 0.5)).hashCode())
        assertNotEquals(child, child.copy(traits = emptySet()))

        val (genes, traits, personality) = child
        assertEquals(child.genes, genes)
        assertEquals(child.traits, traits)
        assertEquals(child.personality, personality)
        assertTrue(child.toString().contains("fast"))
    }
}
