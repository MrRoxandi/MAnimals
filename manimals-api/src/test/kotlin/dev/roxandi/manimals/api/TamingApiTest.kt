package dev.roxandi.manimals.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

private class Wild : Animal {
    override val id: UUID = UUID(1, 1)
    override val species: NamespacedId = NamespacedId.of("horse")
}

class TamingApiTest {
    @Test
    fun `transfer and theft have independent event handlers`() {
        val animal = Wild()
        val a = UUID(1, 2)
        val b = UUID(1, 3)
        val event = AnimalOwnershipTransfer(animal, a, b)
        assertSame(AnimalOwnershipTransfer.getHandlerList(), event.handlers)
        assertEquals(a, event.previous)
        assertEquals(b, event.owner)
        val theft = AnimalTheftEvent(animal, b)
        assertSame(AnimalTheftEvent.getHandlerList(), theft.handlers)
        assertEquals(b, theft.player)
        assertNotEquals(event.handlers, theft.handlers)
    }

    @Test
    fun `the method names are listed once`() {
        assertEquals(5, TamingMethods.ALL.size)
        assertTrue(TamingMethods.FEEDING in TamingMethods.ALL)
        assertEquals(
            setOf("tamed", "care", "hit", "hunger", "absence", "fled", "addon"),
            setOf(
                BondReasons.TAMED,
                BondReasons.CARE,
                BondReasons.HIT,
                BondReasons.HUNGER,
                BondReasons.ABSENCE,
                BondReasons.FLED,
                BondReasons.ADDON,
            ),
        )
    }

    @Test
    fun `a tame event can be cancelled and a bond event reports the change`() {
        val animal = Wild()
        val player = UUID(2, 2)
        val tame = AnimalTameEvent(animal, player, TamingMethods.FEEDING)
        assertFalse(tame.isCancelled)
        tame.isCancelled = true
        assertTrue(tame.isCancelled)
        assertSame(AnimalTameEvent.getHandlerList(), tame.handlers)
        assertEquals(player, tame.player)
        assertEquals(TamingMethods.FEEDING, tame.method)
        val bond = AnimalBondChangeEvent(animal, 10.0, 12.0, BondReasons.CARE)
        assertSame(AnimalBondChangeEvent.getHandlerList(), bond.handlers)
        assertNotEquals(bond.before, bond.after)
        assertEquals(BondReasons.CARE, bond.reason)
        assertSame(animal, bond.animal)
    }

    @Test
    fun `services have no taming module by default`() {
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
        assertEquals(null, services.taming())
        assertEquals(null, services.lifeJournal())
        assertEquals(null, services.ownership())
        assertEquals(null, services.ownerIndex())
        assertEquals(null, services.pedigree())
        assertEquals(null, services.protection())
    }
}
