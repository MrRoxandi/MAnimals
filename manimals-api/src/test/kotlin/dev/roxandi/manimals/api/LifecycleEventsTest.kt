package dev.roxandi.manimals.api

import org.bukkit.event.Cancellable
import org.bukkit.event.Event
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class LifecycleEventsTest {
    private val id = UUID(1, 1)
    private val body = UUID(1, 2)
    private val species = NamespacedId.of("pigeon")
    private val profile = "city"

    @Test
    fun `only the request can veto and each event has a distinct Bukkit subscription`() {
        val spawn = AnimalSpawn(id, species, profile, "blue", SpawnCause.API, body, 1.0, 2.0, 3.0)
        val request = AnimalSpawnRequest(spawn)
        assertFalse(request.isCancelled)
        request.isCancelled = true
        assertTrue(request.isCancelled)
        val success = AnimalSpawned(spawn, body)
        val failed = AnimalSpawnFailed(spawn, SpawnFailure.VETO)
        assertSame(spawn, request.spawn)
        assertSame(spawn, success.spawn)
        assertSame(spawn, failed.spawn)
        assertEquals(body, success.bodyId)
        assertEquals(SpawnFailure.VETO, failed.reason)
        assertEquals(listOf(1.0, 2.0, 3.0), listOf(spawn.x, spawn.y, spawn.z))
        assertEquals(body, spawn.worldId)
        assertEquals("blue", spawn.breed)
        assertEquals(SpawnCause.API, spawn.cause)
        val bind = AnimalMaterialized(id, body, species, profile, MaterializationCause.RESTORE)
        val unbind = AnimalDematerialized(id, body, species, profile, DematerializationCause.UNLOAD)
        val retire = AnimalRetired(id, body, species, profile, RetirementCause.EXPLICIT)
        assertEquals(setOf(id), setOf(bind.id, unbind.id, retire.id, spawn.id))
        assertEquals(setOf(species), setOf(bind.species, unbind.species, retire.species, spawn.species))
        assertEquals(setOf(body), setOf(bind.bodyId, unbind.bodyId, retire.bodyId))
        assertEquals(setOf(profile), setOf(bind.profile, unbind.profile, retire.profile, spawn.profile))
        assertEquals(MaterializationCause.RESTORE, bind.cause)
        assertEquals(DematerializationCause.UNLOAD, unbind.cause)
        assertEquals(RetirementCause.EXPLICIT, retire.cause)
        val accepted = AnimalCommandAccepted(id, body, "sit", id)
        val completed = AnimalCommandCompleted(id, body, "sit", id, PetCommandExecution.EXECUTED)
        assertEquals(accepted.id, completed.id)
        assertEquals(accepted.commandId, completed.commandId)
        assertEquals(accepted.player, completed.player)
        assertEquals(accepted.name, completed.name)
        assertEquals(PetCommandExecution.EXECUTED, completed.execution)
        val path = AnimalPathEvent(id, body, PathResult.NoPath, Cell(1, 2, 3))
        assertEquals(id, path.id)
        assertEquals(body, path.bodyId)
        assertEquals(PathResult.NoPath, path.result)
        assertEquals(Cell(1, 2, 3), path.destination)
        val events = listOf<Event>(request, success, failed, bind, unbind, retire, accepted, completed, path)
        assertEquals(listOf(request), events.filterIsInstance<Cancellable>())
        assertEquals(events.size, events.map { it.handlers }.distinct().size)
        events.forEach { assertSame(it.handlers, it.javaClass.getMethod("getHandlerList").invoke(null)) }
    }
}
