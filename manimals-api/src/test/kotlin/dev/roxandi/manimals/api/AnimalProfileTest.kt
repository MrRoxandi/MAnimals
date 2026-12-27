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
    fun `companion query copies the collection and preserves immutable change and command details`() {
        val owner = UUID(1, 2)
        val id = UUID(1, 3)
        val pet = CompanionEntry(id, owner, NamespacedId.of("cat"), "pet", CompanionStatus.RECOVERING, 5, 6, "tabby")
        val input = mutableListOf(pet)
        val result = CompanionRead.Ready(input)
        input.clear()
        val saved = result.entries.single()
        assertEquals(id, saved.id)
        assertEquals(owner, saved.owner)
        assertEquals("cat", saved.species.path)
        assertEquals("pet", saved.profile)
        assertEquals(CompanionStatus.RECOVERING, saved.status)
        assertEquals(5L, saved.revision)
        assertEquals(6L, saved.readyAtTick)
        assertEquals("tabby", saved.variant)
        val response = CompanionResult(CompanionOutcome.OK, id, RecallResult.RECALLED)
        assertEquals(CompanionOutcome.OK, response.outcome)
        assertEquals(id, response.id)
        assertEquals(RecallResult.RECALLED, response.recall)
        val event = OwnershipChanged(id, null, owner)
        assertSame(OwnershipChanged.getHandlerList(), event.handlers)
        assertEquals(id, event.id)
        assertEquals(null, event.previous)
        assertEquals(owner, event.owner)
        val profile = AnimalProfile(AnimalProfile("pet"), true, 6, true)
        assertTrue(profile.dismissOnDeparture && profile.allowAdoption)
        assertEquals(6, profile.recoveryTicks)
    }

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
