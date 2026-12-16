package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.behavior.local
import dev.roxandi.manimals.core.scheduler.regionized
import org.bukkit.Server
import org.bukkit.command.CommandSender
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import java.util.UUID

// How far `/ma inspect` and `/ma behavior` look for the animal a player points at.
private const val TARGET_REACH = 10.0

/** Finds the animal a `/ma` subcommand works on, and the species ids its suggestions offer. */
internal class MaTargets(
    private val actions: MaActions,
    private val server: Server,
) {
    /** The entity named by [text] as a UUID, or the one the [sender] looks at when [text] is null. */
    fun entity(
        sender: CommandSender,
        text: String?,
    ): Entity? {
        val id = text?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val target =
            if (text == null) {
                // The ten-block ray can cross into any adjacent chunk.
                (sender as? Player)
                    ?.takeIf { it.local() && (!regionized || server.isOwnedByCurrentRegion(it.location, 1)) }
                    ?.getTargetEntity(TARGET_REACH.toInt())
            } else {
                id?.let(server::getEntity)
            }
        return target?.takeIf { it.local() }
    }

    /** The species ids that start with [prefix], in the form the suggestions show. */
    fun speciesIds(prefix: String): List<String> =
        actions
            .species()
            .map { it.id }
            .filter { it.value.startsWith(prefix) || it.path.startsWith(prefix) }
            .map { it.value }
}
