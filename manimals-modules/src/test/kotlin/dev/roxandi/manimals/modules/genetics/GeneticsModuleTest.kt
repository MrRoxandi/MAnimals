package dev.roxandi.manimals.modules.genetics

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.api.PersonalityAxis
import dev.roxandi.manimals.api.Spawner
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.modules.shared.FakeRegistries
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.writeText

private val SPECIES = NamespacedId.of("test")

private class TestAnimal(
    override val genes: Map<String, Gene> = emptyMap(),
    override val traits: Set<String> = emptySet(),
    override val personality: Map<String, Double> = emptyMap(),
    override val breed: String? = null,
) : Animal {
    override val id: UUID = UUID.randomUUID()
    override val species: NamespacedId = SPECIES
}

private class TestServices(
    private val species: CompiledSpecies?,
) : MAnimals {
    override fun animals(): Animals = error("not used")

    override fun species(): Species =
        object : Species {
            override fun get(id: NamespacedId): CompiledSpecies? = species?.takeIf { it.id == id }

            override fun all(): Collection<CompiledSpecies> = listOfNotNull(species)
        }

    override fun spawner(): Spawner = error("not used")

    override fun modules(): Modules = error("not used")

    override fun control(): AnimalControl = error("not used")

    override fun texts(): Texts = error("not used")

    override fun card(): CardSettings = error("not used")
}

private val SNAPSHOT =
    object : ContentSnapshot {
        override val revision: Long = 1
    }

private fun testSpecies(): CompiledSpecies =
    CompiledSpecies(
        id = SPECIES,
        name = null,
        body = BodySpec.Vanilla(EntityType.CHICKEN),
        movement = MovementClass.GROUND,
        stages = emptyList(),
        modules = emptyList(),
        animations = emptyMap(),
        animationFallback = emptyMap(),
        tags = emptySet(),
        genes = mapOf("size" to GeneSpec.Range(0.85, 1.15, 0.03, false)),
        personality = mapOf("bravery" to 0.2),
        breeds = emptyMap(),
        cosmeticSlots = emptyMap(),
        maxAttached = null,
        removedGoals = emptySet(),
    )

class GeneticsModuleTest {
    @TempDir
    lateinit var root: Path

    @Test
    @Tag("R-GEN-01")
    fun `the module registers the genetics service`() {
        val registries = FakeRegistries()
        val module = GeneticsModule(TestServices(testSpecies()))

        module.onLoad(registries)

        assertEquals(module.id, registries.genetics.get(module.id)?.id)
        assertNotNull(registries.genetics.get(module.id))
    }

    @Test
    @Tag("R-GEN-01")
    fun `a cross of two parents gives the data of a newborn`() {
        val module = GeneticsModule(TestServices(testSpecies()))
        module.onLoad(FakeRegistries())
        module.onEnable(SNAPSHOT)
        val mother = TestAnimal(genes = mapOf("size" to Gene.Number(1.0)), personality = mapOf("bravery" to 0.2))
        val father = TestAnimal(genes = mapOf("size" to Gene.Number(1.1)), personality = mapOf("bravery" to 0.4))

        val child = module.offspring(mother, father, 5)

        val size = (child.genes.getValue("size") as Gene.Number).value
        assertTrue(size in 0.85..1.15)
        assertTrue("bravery" in child.personality)
        assertEquals(Offspring(child.genes, child.traits, child.personality), module.offspring(mother, father, 5))
    }

    @Test
    @Tag("R-PERS-02")
    fun `the character axes of the server are rolled for a newborn`() {
        val registries = FakeRegistries()
        registries.personalityAxes.register(
            object : PersonalityAxis {
                override val id: NamespacedId = NamespacedId.of("courage")
            },
        )
        val module = GeneticsModule(TestServices(testSpecies()))
        module.onLoad(registries)
        module.onEnable(SNAPSHOT)

        val child = module.offspring(TestAnimal(), TestAnimal(), 5)

        assertEquals(setOf("courage"), child.personality.keys)
    }

    @Test
    @Tag("R-GEN-06")
    fun `an unknown species keeps the data of the mother`() {
        val module = GeneticsModule(TestServices(null))
        module.onLoad(FakeRegistries())
        val mother = TestAnimal(genes = mapOf("size" to Gene.Number(1.0)), traits = setOf("fast"))

        val child = module.offspring(mother, TestAnimal(), 5)

        assertEquals(mother.genes, child.genes)
        assertEquals(setOf("fast"), child.traits)
    }

    @Test
    fun `the settings of the server are read and a wrong one is reported`() {
        val log = mutableListOf<String>()
        root.resolve("config.yml").writeText(
            """
            traits:
              inherit_mult: -1
            personality:
              inheritance: 2
            """.trimIndent(),
        )
        val module = GeneticsModule(TestServices(testSpecies()), root) { log += it }

        module.onLoad(FakeRegistries())
        module.onEnable(SNAPSHOT)
        module.onReload(SNAPSHOT)

        assertEquals(4, log.size, log.toString())
        assertNotNull(module.offspring(TestAnimal(), TestAnimal(), 5))
    }
}
