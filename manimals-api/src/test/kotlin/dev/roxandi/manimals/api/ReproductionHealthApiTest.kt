package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef
import org.bukkit.Location
import org.bukkit.persistence.PersistentDataContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

private val HORSE = NamespacedId.of("horse")
private val ITEM = ItemRef("minecraft", "wheat")

private class Plain : Animal {
    override val id: UUID = UUID(1, 2)
    override val species: NamespacedId = HORSE
}

private object PlainModule : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("plain")
}

private object PlainGenetics : Genetics {
    override val id: NamespacedId = NamespacedId.of("plain_genetics")

    override fun offspring(
        mother: Animal,
        father: Animal,
        seed: Long,
    ): Offspring = Offspring(emptyMap(), emptySet(), emptyMap())
}

private object PlainCodec : ModuleDataCodec<String> {
    override val id: NamespacedId = NamespacedId.of("plain_codec")
    override val version: Int = 1

    override fun encode(
        value: String,
        into: PersistentDataContainer,
    ) = Unit

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): String = ""
}

class ReproductionHealthApiTest {
    private val offspring = Offspring(emptyMap(), emptySet(), emptyMap())

    @Test
    fun `reproduction and incubation specs compare by value`() {
        val incubation = IncubationSpec(10, 5, true, setOf(ITEM), ITEM, 2, 4.0, 0.5)
        val spec = ReproductionSpec(0.5, 100, 1.5, 20, 10, setOf("spring"), incubation, ITEM, null, 6.0, 0.1)
        assertEquals(spec, spec.copy())
        assertEquals(spec.hashCode(), spec.copy().hashCode())
        assertNotEquals(spec, spec.copy(gestation = 1))
        assertEquals(incubation, incubation.copy())
        assertTrue(spec.toString().contains("gestation=100"))
        assertTrue(incubation.toString().contains("clutch=2"))
        assertEquals(2, incubation.clutch)
        assertEquals(100L, spec.component2())
    }

    @Test
    fun `disease specs have safe defaults and compare by value`() {
        val disease = DiseaseSpec()
        assertEquals(0.0, disease.dailyRisk)
        assertNull(disease.contagion)
        assertEquals(DiseaseRiskFactors(), disease.risk)
        val cure = CureSpec(ITEM, 0.5, 2.0)
        val full =
            disease.copy(
                dailyRisk = 0.1,
                contagion = ContagionSpec(20, 3.0, 0.2),
                symptoms = DiseaseSymptoms(40, 1.0),
                cure = cure,
                immunity = 100.0,
                immunityPenalty = 0.5,
            )
        assertEquals(full, full.copy())
        assertEquals(full.hashCode(), full.copy().hashCode())
        assertNotEquals(disease, full)
        assertTrue(full.toString().contains("dailyRisk=0.1"))
        assertEquals(cure, full.cure)
        assertEquals(ContagionSpec(20, 3.0, 0.2).toString(), full.contagion.toString())
        assertEquals(DiseaseSymptoms(40, 1.0), full.symptoms)
        val factors = DiseaseRiskFactors(seasons = mapOf("winter" to 2.0)).copy(crowdLimit = 3)
        assertEquals(3, factors.crowdLimit)
        assertEquals(factors.hashCode(), factors.copy().hashCode())
        assertTrue(factors.toString().contains("winter"))
    }

    @Test
    fun `breed and birth events can be cancelled and carry their parties`() {
        val dam = Plain()
        val sire = Plain()
        val place = Location(null, 1.0, 2.0, 3.0)
        val breed = AnimalBreedEvent(dam, sire, place, HORSE)
        assertFalse(breed.isCancelled)
        breed.isCancelled = true
        assertTrue(breed.isCancelled)
        assertSame(AnimalBreedEvent.getHandlerList(), breed.handlers)
        assertSame(dam, breed.dam)
        assertSame(sire, breed.sire)
        assertEquals(place, breed.location)
        assertEquals(HORSE, breed.species)

        val parents = Parents(sire.id, dam.id)
        val pre = AnimalBirthEvent.Pre(HORSE, parents, place, offspring)
        assertFalse(pre.isCancelled)
        pre.isCancelled = true
        pre.offspring = offspring.copy(traits = setOf("calm"))
        assertTrue(pre.isCancelled)
        assertEquals(setOf("calm"), pre.offspring.traits)
        assertSame(AnimalBirthEvent.Pre.getHandlerList(), pre.handlers)
        assertEquals(parents, pre.parents)
        assertEquals(HORSE, pre.species)
        assertEquals(place, pre.location)

        val born = AnimalBirthEvent(dam, parents)
        assertSame(AnimalBirthEvent.getHandlerList(), born.handlers)
        assertSame(dam, born.newborn)
        assertEquals(parents, born.parents)
    }

    @Test
    fun `an imprint compares by value`() {
        val player = UUID(3, 4)
        val imprint = Imprint(player, 0.4, true)
        assertEquals(imprint, imprint.copy())
        assertEquals(imprint.hashCode(), imprint.copy().hashCode())
        assertNotEquals(imprint, imprint.copy(owner = false))
        assertTrue(imprint.toString().contains("trust=0.4"))
        assertEquals(player, imprint.player)
    }

    @Test
    fun `an animal has no lived ticks by default`() {
        assertEquals(0L, Plain().livedTicks)
    }

    @Test
    fun `default control and spawner members do nothing`() {
        val animal = Plain()
        val control = QuietBody()
        assertTrue(control.allows(animal, "example:legacy"))
        val spawner =
            object : Spawner {
                override fun spawn(
                    species: NamespacedId,
                    location: Location,
                    breed: String?,
                ): Animal = animal
            }
        val at = Location(null, 0.0, 0.0, 0.0)
        assertNull(spawner.spawnProfile(HORSE, at, "unknown"))
        assertNull(spawner.spawnOffspringProfile(HORSE, at, offspring, "unknown"))
        assertNull(spawner.spawnOffspringProfile(HORSE, at, offspring, "legacy"))
        assertNull(spawner.spawnOffspringIf(HORSE, at, offspring, "legacy") { true })
        assertNull(spawner.spawnOffspringIf(HORSE, at, offspring, "legacy") { false })
        assertNull(control.body(animal))
        assertNull(control.stationAt(Location(null, 0.0, 0.0, 0.0)))
        assertFalse(control.inState(animal, "activity/rest"))
        assertNull(control.readData(animal, PlainCodec))
        assertFalse(control.writeData(animal, PlainCodec, "x"))
        assertFalse(control.reserveData(animal, PlainCodec, "x") { error("unsupported") })
        assertNull(
            object : Spawner {
                override fun spawn(
                    species: NamespacedId,
                    location: Location,
                    breed: String?,
                ): Animal? = null
            }.spawnOffspring(HORSE, Location(null, 0.0, 0.0, 0.0), offspring),
        )
        PlainModule.onDisable()
        PlainModule.onForget(animal)
        PlainModule.onSimulate(SimulationTurn(animal, Lod.FULL, 1))
        assertTrue(PlainModule.requires.isEmpty() && PlainModule.replaces.isEmpty())
    }

    @Test
    fun `genetics crosses only the species of its mother by default`() {
        val animal = Plain()
        assertEquals(offspring, PlainGenetics.offspring(HORSE, animal, animal, 1))
        assertNull(PlainGenetics.offspring(NamespacedId.of("donkey"), animal, animal, 1))
        assertEquals(0, PlainGenetics.priority)
    }
}

private class QuietBody : AnimalControl {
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
