package dev.roxandi.manimals.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

class StorageApiTest {
    @Test
    fun `a stored animal holds what it was given`() {
        val entry = StoredAnimal(UUID(1, 1), UUID(2, 2), NamespacedId.of("horse"), "Bella", byteArrayOf(7), 5)
        assertEquals(UUID(1, 1), entry.token)
        assertEquals(UUID(2, 2), entry.owner)
        assertEquals("Bella", entry.name)
        assertEquals(7, entry.data.single())
        assertEquals(5L, entry.tick)
    }

    @Test
    fun `services have no storage by default`() {
        val services =
            object : MAnimals {
                override fun animals(): Animals = error("not used")

                override fun species(): Species = error("not used")

                override fun spawner(): Spawner = error("not used")

                override fun modules(): Modules = error("not used")

                override fun control(): AnimalControl = error("not used")

                override fun texts(): Texts = error("not used")

                override fun card(): CardSettings = error("not used")
            }
        assertNull(services.storage())
        assertNull(services.storedAnimals())
        assertNull(services.genetics())
        assertNull(services.reproduction())
        assertNull(services.taming())
        assertNull(services.pedigree())
        assertEquals(0L, services.gameTick())
    }
}

class PetApiTest {
    @Test
    fun `the commands are listed in order`() {
        assertEquals(listOf("follow", "stay", "sit", "home", "guard"), PetCommands.ALL)
        assertEquals("follow", PetCommands.FOLLOW)
        assertEquals("stay", PetCommands.STAY)
        assertEquals("sit", PetCommands.SIT)
        assertEquals("home", PetCommands.HOME)
        assertEquals("guard", PetCommands.GUARD)
    }
}

class CosmeticsApiTest {
    @Test
    fun `a cosmetic holds its renders and the reasons are named`() {
        val part = CosmeticRender.Part("saddle/leather")
        val items = mapOf("minecraft:saddle" to null)
        val cosmetic = Cosmetic("saddle", items, "saddle", mapOf("horse" to part), emptyMap(), false, null)
        assertEquals("saddle", cosmetic.slot)
        assertEquals(part, cosmetic.species["horse"])
        assertEquals(emptyList<String>(), cosmetic.hides)
        assertEquals(CosmeticRender.Composite(listOf(part)), CosmeticRender.Composite(listOf(part)))
        assertEquals("no_render", CosmeticReasons.NO_RENDER)
        assertEquals(
            listOf("not_a_cosmetic", "no_bone", "stage", "slot_full", "conflict", "too_many", "no_slot", "not_allowed"),
            listOf(
                CosmeticReasons.NOT_A_COSMETIC,
                CosmeticReasons.NO_BONE,
                CosmeticReasons.STAGE,
                CosmeticReasons.SLOT_FULL,
                CosmeticReasons.CONFLICT,
                CosmeticReasons.TOO_MANY,
                CosmeticReasons.NO_SLOT,
                CosmeticReasons.NOT_ALLOWED,
            ),
        )
    }

    @Test
    fun `services have no cosmetics, models or tracker by default`() {
        val services =
            object : MAnimals {
                override fun animals(): Animals = error("not used")

                override fun species(): Species = error("not used")

                override fun spawner(): Spawner = error("not used")

                override fun modules(): Modules = error("not used")

                override fun control(): AnimalControl = error("not used")

                override fun texts(): Texts = error("not used")

                override fun card(): CardSettings = error("not used")
            }
        assertNull(services.cosmetics())
        assertNull(services.models())
        assertNull(services.pet())
        assertEquals(emptyMap<String, Cosmetic>(), services.cosmeticCatalog())
    }
}

class ControlDefaultsTest {
    @Test
    fun `the control has no tracker or model by default and an attachment keeps its fit`() {
        val control =
            object : AnimalControl {
                override fun needs(animal: Animal) = emptyMap<NamespacedId, Double>()

                override fun setNeeds(
                    animal: Animal,
                    values: Map<NamespacedId, Double>,
                ) = Unit

                override fun weight(animal: Animal) = 1.0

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
        val animal =
            object : Animal {
                override val id = UUID(1, 1)
                override val species = NamespacedId.of("horse")
            }
        assertNull(control.tracker(animal))
        assertNull(control.modelOf(animal))
        assertNull(control.body(animal))
        val attach = CosmeticRender.Attach("cosmetics/bow", "cos#head")
        assertEquals(attach, attach.copy())
        assertEquals(attach.hashCode(), attach.copy().hashCode())
        assertEquals(false, attach.sizeFromBone)
        assertEquals("cos#head", attach.bone)
        assertEquals("cosmetics/bow", attach.model)
        assertEquals(1.0, attach.fit.scale)
        assertEquals(true, attach.toString().contains("bow"))
    }
}
