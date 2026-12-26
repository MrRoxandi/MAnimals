package dev.roxandi.manimals.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

class AnimalProfileTest {
    @Test
    fun `snapshots own immutable collections and events contain only IDs and policy values`() {
        val capabilities = mutableSetOf("behavior", "other:skill")
        val commands = mutableMapOf("sit" to 10.0)
        val species = mutableSetOf(NamespacedId.of("cat"))
        val policy =
            AnimalProfile(
                "companion",
                capabilities,
                damage = DamagePolicy.SAFE,
                forage = ForagePolicy.VISUAL_FORAGE,
                lod = LodPolicy.OWNER,
                pauseOffline = true,
                allowRecall = true,
                whistleTrust = 10.0,
                commandTrust = commands,
                startTrust = 12.0,
                maxActivePerOwner = 1,
                species = species,
            )
        capabilities.clear()
        commands.clear()
        species.clear()
        assertTrue(policy.allows("manimals:behavior"))
        assertTrue(policy.allows("other:skill"))
        assertFalse(policy.allows("skill"))
        assertThrows<UnsupportedOperationException> { (policy.capabilities as MutableSet).clear() }
        assertEquals(10.0, policy.commandTrust["sit"])
        assertEquals(NamespacedId.of("cat"), policy.species.single())
        assertEquals(AnimalLifecycle.PERSISTENT, policy.lifecycle)
        assertEquals(12.0, policy.startTrust)
        assertEquals(10.0, policy.whistleTrust)
        assertEquals(1, policy.maxActivePerOwner)
        assertEquals(LodPolicy.OWNER, policy.lod)
        assertEquals(DamagePolicy.SAFE, policy.damage)
        assertEquals(ForagePolicy.VISUAL_FORAGE, policy.forage)
        assertTrue(policy.pauseOffline && policy.allowRecall)
        val event = AnimalProfileChanged(UUID(1, 2), AnimalProfile.LEGACY, policy)
        assertSame(AnimalProfileChanged.getHandlerList(), event.handlers)
        assertEquals(UUID(1, 2), event.id)
        assertEquals("legacy", event.previous.id)
        assertEquals("companion", event.current.id)
    }
}
