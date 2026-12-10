package dev.roxandi.manimals.modules.genetics.domain

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.TraitSpec
import dev.roxandi.manimals.engine.random.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.math.abs

private val SPECIES = NamespacedId.of("test")

private class TestAnimal(
    override val genes: Map<String, Gene> = emptyMap(),
    override val traits: Set<String> = emptySet(),
    override val personality: Map<String, Double> = emptyMap(),
) : Animal {
    override val id: UUID = UUID.randomUUID()
    override val species: NamespacedId = SPECIES
}

private fun species(
    genes: Map<String, GeneSpec> = emptyMap(),
    traits: Map<String, TraitSpec> = emptyMap(),
    personality: Map<String, Double> = emptyMap(),
): CompiledSpecies =
    CompiledSpecies(
        id = SPECIES,
        name = null,
        body = BodySpec.Carrier(1.0, 1.0),
        movement = MovementClass.GROUND,
        stages = emptyList(),
        modules = emptyList(),
        animations = emptyMap(),
        animationFallback = emptyMap(),
        tags = emptySet(),
        genes = genes,
        personality = personality,
        breeds = emptyMap(),
        cosmeticSlots = emptyMap(),
        maxAttached = null,
        removedGoals = emptySet(),
        traits = traits,
    )

private fun range(
    min: Double,
    max: Double,
    mutation: Double = 0.0,
    sd: Double = 0.0,
    duration: Boolean = false,
) = GeneSpec.Range(min, max, mutation, duration, sd)

class GeneticsDomainTest {
    @Test
    @Tag("R-GEN-01")
    fun `a child gene stays inside the bounds of the species`() {
        val spec = range(0.2, 0.8, mutation = 0.1)
        val random = SeededRandom(7)
        repeat(1_000) {
            val value = inheritedNumber(spec, -10.0, 10.0, random)
            assertTrue(value in 0.2..0.8, "the child gene $value left 0.2..0.8")
        }
    }

    @Test
    @Tag("R-GEN-01")
    fun `the child gene is the mean of the parents plus a mutation`() {
        val spec = range(0.0, 1.0, mutation = 0.05)
        val random = SeededRandom(3)
        val values = List(1_000) { inheritedNumber(spec, 0.4, 0.6, random) }
        val average = values.average()
        assertTrue(abs(average - 0.5) < 0.01, "the mean of the children was $average")
        assertTrue(values.any { it < 0.5 } && values.any { it > 0.5 })
    }

    @Test
    @Tag("R-GEN-02")
    fun `a recessive phenotype shows only on a homozygote`() {
        val spec = GeneSpec.Alleles(listOf("W", "B", "s"))
        for (first in spec.alleles) {
            for (second in spec.alleles) {
                val phenotype = phenotype(Gene.Alleles(first, second), spec)
                if (phenotype == "s") {
                    assertEquals("s", first, "a recessive phenotype of $first/$second")
                    assertEquals("s", second, "a recessive phenotype of $first/$second")
                }
                assertEquals(phenotype, phenotype(Gene.Alleles(second, first), spec))
            }
        }
        assertEquals("W", phenotype(Gene.Alleles("B", "W"), spec))
        assertEquals("B", phenotype(Gene.Alleles("s", "B"), spec))
    }

    @Test
    @Tag("R-GEN-02")
    fun `a child takes one allele from each parent`() {
        val spec = GeneSpec.Alleles(listOf("W", "B", "s"))
        val mother = TestAnimal(genes = mapOf("color" to Gene.Alleles("W", "W")))
        val father = TestAnimal(genes = mapOf("color" to Gene.Alleles("B", "s")))
        val species = species(genes = mapOf("color" to spec))
        repeat(200) { seed ->
            val child =
                cross(species, mother, father, seed.toLong(), emptyList()).genes.getValue("color") as Gene.Alleles
            assertEquals("W", child.first, "the mother W/W gave ${child.first}")
            assertTrue(child.second in setOf("B", "s"), "the father B/s gave ${child.second}")
        }
        val firsts =
            (0 until 200)
                .map {
                    val child =
                        cross(species, mother, father, it.toLong(), emptyList()).genes.getValue("color") as Gene.Alleles
                    child.second
                }.toSet()
        assertEquals(setOf("B", "s"), firsts)
    }

    @Test
    @Tag("R-GEN-02")
    fun `a gene a parent lacks is rolled from the species`() {
        val spec = range(0.0, 1.0)
        val child = inheritGene(spec, null, null, SeededRandom(1)) as Gene.Number
        assertTrue(child.value in 0.0..1.0)
        val alleles = inheritGene(GeneSpec.Alleles(listOf("A", "B")), null, null, SeededRandom(1)) as Gene.Alleles
        assertTrue(alleles.first in setOf("A", "B") && alleles.second in setOf("A", "B"))
    }

    @Test
    @Tag("R-GEN-04")
    fun `trait frequencies match the chance without a parent within two percent`() {
        val traits = mapOf("fast" to TraitSpec("fast", 0.1))
        val random = SeededRandom(11)
        val count = (0 until BIRTHS).count { inheritedTraits(traits, emptySet(), emptySet(), random).contains("fast") }
        assertNear(0.1, count.toDouble() / BIRTHS)
    }

    @Test
    @Tag("R-GEN-04")
    fun `a trait of a parent is five times as likely and stays under the cap`() {
        val traits = mapOf("fast" to TraitSpec("fast", 0.1))
        val random = SeededRandom(12)
        val inherited =
            (0 until BIRTHS).count {
                inheritedTraits(traits, setOf("fast"), emptySet(), random).contains("fast")
            }
        assertNear(0.5, inherited.toDouble() / BIRTHS)

        val common = mapOf("fast" to TraitSpec("fast", 0.5))
        val capped =
            (0 until BIRTHS).count {
                inheritedTraits(
                    common,
                    emptySet(),
                    setOf("fast"),
                    random,
                    GeneticsRules(maxChance = 0.6),
                ).contains("fast")
            }
        assertNear(0.6, capped.toDouble() / BIRTHS)
    }

    @Test
    @Tag("R-GEN-06")
    fun `a breed mean rolls a normal gene around it and stays inside the bounds`() {
        val spec = range(0.0, 100.0, sd = 10.0)
        val random = SeededRandom(13)
        val values = List(10_000) { wildNumber(spec, 70.0, random) }
        assertTrue(values.all { it in 0.0..100.0 })
        assertTrue(abs(values.average() - 70.0) < 0.5, "the mean was ${values.average()}")
        assertTrue(values.count { it > 70.0 } in 4_500..5_500, "the normal roll was lopsided")
    }

    @Test
    @Tag("R-GEN-06")
    fun `without a mean or a spread the roll is uniform`() {
        val spec = range(0.0, 1.0)
        val random = SeededRandom(14)
        val values = List(10_000) { wildNumber(spec, null, random) }
        assertTrue(values.all { it in 0.0..1.0 })
        assertTrue(abs(values.average() - 0.5) < 0.02, "the mean was ${values.average()}")
    }

    @Test
    @Tag("R-PERS-02")
    fun `a child character is the mean of the parents with the inheritance`() {
        val rules = GeneticsRules(personalityInheritance = 0.6, personalitySpread = 0.1)
        val random = SeededRandom(15)
        val values =
            List(2_000) {
                inheritedPersonality(
                    listOf("bravery"),
                    mapOf("bravery" to 0.5),
                    mapOf("bravery" to 0.2),
                    mapOf("bravery" to 0.4),
                    random,
                    rules,
                ).getValue("bravery")
            }
        // 0.3 * 0.6 + 0.5 * 0.4 = 0.38
        assertTrue(abs(values.average() - 0.38) < 0.01, "the mean was ${values.average()}")
        assertTrue(values.all { it in 0.0..1.0 })
    }

    @Test
    @Tag("R-PERS-02")
    fun `a character without parents comes from the species`() {
        val random = SeededRandom(16)
        val values =
            List(2_000) {
                inheritedPersonality(
                    listOf("bravery"),
                    mapOf("bravery" to 0.2),
                    emptyMap(),
                    emptyMap(),
                    random,
                    GeneticsRules(personalitySpread = 0.15),
                ).getValue("bravery")
            }
        assertTrue(abs(values.average() - 0.2) < 0.01, "the mean was ${values.average()}")
        assertTrue(values.all { it in 0.05..0.35 })
    }

    @Test
    @Tag("R-PERS-02")
    fun `an axis no side sets is the middle of the scale`() {
        val value =
            inheritedPersonality(emptyList(), emptyMap(), emptyMap(), emptyMap(), SeededRandom(1)).keys
        assertTrue(value.isEmpty())
        val rolled =
            inheritedPersonality(listOf("curiosity"), emptyMap(), emptyMap(), emptyMap(), SeededRandom(1))
                .getValue("curiosity")
        assertTrue(rolled in 0.35..0.65)
    }

    @Test
    @Tag("R-GEN-01")
    fun `a duration gene stays a whole number of ticks`() {
        val spec = range(1.0, 100.0, mutation = 5.0, duration = true)
        val random = SeededRandom(17)
        repeat(200) {
            val value = inheritedNumber(spec, 40.0, 41.0, random)
            assertEquals(value, Math.floor(value))
        }
    }

    @Test
    @Tag("R-GEN-01")
    fun `one seed gives the same child`() {
        val species =
            species(
                genes =
                    mapOf(
                        "speed" to range(0.1, 0.3, mutation = 0.02),
                        "color" to GeneSpec.Alleles(listOf("W", "B")),
                    ),
                traits = mapOf("fast" to TraitSpec("fast", 0.5)),
                personality = mapOf("bravery" to 0.4),
            )
        val mother =
            TestAnimal(
                genes = mapOf("speed" to Gene.Number(0.2), "color" to Gene.Alleles("W", "B")),
                personality = mapOf("bravery" to 0.3),
            )
        val father =
            TestAnimal(
                genes = mapOf("speed" to Gene.Number(0.25), "color" to Gene.Alleles("B", "B")),
                personality = mapOf("bravery" to 0.5),
            )
        val axes = listOf("bravery", "aggression")
        val first = cross(species, mother, father, 42, axes)
        val second = cross(species, mother, father, 42, axes)
        assertEquals(first, second)
        assertEquals(setOf("speed", "color"), first.genes.keys)
        assertEquals(setOf("bravery", "aggression"), first.personality.keys)
        assertTrue(cross(species, mother, father, 43, axes) != first)
    }

    @Test
    @Tag("R-GEN-02")
    fun `an allele outside the species order ranks last`() {
        val spec = GeneSpec.Alleles(listOf("W", "B"))
        assertEquals("W", phenotype(Gene.Alleles("odd", "W"), spec))
        assertEquals("B", phenotype(Gene.Alleles("odd", "B"), spec))
    }

    private fun assertNear(
        expected: Double,
        actual: Double,
    ) {
        assertTrue(abs(expected - actual) <= 0.02, "expected $expected, got $actual")
    }

    private companion object {
        const val BIRTHS = 10_000
    }
}
