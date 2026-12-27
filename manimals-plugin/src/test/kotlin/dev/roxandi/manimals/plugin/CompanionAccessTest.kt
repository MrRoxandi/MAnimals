package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.CompanionOutcome
import dev.roxandi.manimals.api.CompanionRead
import dev.roxandi.manimals.api.CompanionResult
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.core.command.MaCommands
import org.bukkit.Location
import org.bukkit.Material
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.concurrent.CompletionStage

internal class CompanionAccessTest : CompanionFixture() {
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `whistle during dismissal leaves the body and cooldown alone`(duringRecall: Boolean) {
        val id = grant("whistle").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        val origin = body.location
        world.getBlockAt(12, 99, 10).type = Material.STONE
        player.teleport(Location(world, 12.5, 100.0, 8.5))
        var pending: CompletionStage<CompanionResult>? = null
        if (duringRecall) {
            onRecall = { pending = pets.dismiss(player, id) }
        } else {
            pending = pets.dismiss(player, id)
        }
        val results = mutableListOf<RecallResult>()
        checkNotNull(core.ownership()).recall(id, player) { results += it }
        assertEquals(listOf(RecallResult.BUSY), results)
        assertEquals(origin, body.location)
        assertEquals(CompanionOutcome.OK, checkNotNull(pending).await().outcome)
        onRecall = {}
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        player.teleport(Location(world, 8.5, 100.0, 8.5))
        assertEquals(RecallResult.RECALLED, pets.recall(player, id).await().recall)
        assertEquals(8.5, observation().entry.x)
        assertEquals(RecallResult.COOLDOWN, pets.recall(player, id).await().recall)
    }

    @Test
    fun `staff grant needs the senders base permission until commit and reply`() {
        val commands = MaCommands(core, server)
        val permissions = player.addAttachment(plugin, "manimals.admin.grant", true)
        val args = listOf("grant", other.name, "cat", "purchase")
        generateSequence(player::nextMessage).toList()
        assertTrue(commands.animals(player, args).isEmpty())
        permissions.setPermission("manimals.animals", false)
        repeat(4) { drain() }
        val list = pets.getOwned(other.uniqueId).await() as CompanionRead.Ready
        assertTrue(list.entries.isEmpty())
        assertNull(player.nextMessage())
        assertTrue(commands.animals(player, args).isNotEmpty())
        permissions.setPermission("manimals.animals", true)
        assertTrue(commands.animals(player, args).isEmpty())
        repeat(4) { drain() }
        assertEquals(1, (pets.getOwned(other.uniqueId).await() as CompanionRead.Ready).entries.size)
    }
}
