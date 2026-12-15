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
