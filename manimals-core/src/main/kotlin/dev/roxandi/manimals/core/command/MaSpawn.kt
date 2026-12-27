package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

private const val AT = "--at"
private const val PROFILE = "--profile"

/** `/ma spawn <species> [breed] [gene=value…] [--profile id] [--at world,x,y,z]`. */
internal class MaSpawn(
    private val actions: MaActions,
    private val arguments: MaArguments,
    private val replies: MaReplies,
) {
    /** The lines of one `spawn`; a wrong argument names itself and nothing is spawned. */
    @Suppress("ReturnCount")
    fun run(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> {
        val (rest, at) = arguments.splitAt(raw)
        if (AT in raw && at == null) {
            return listOf(replies.line("command.spawn.at", sender))
        }
        val profile = profile(raw) ?: return listOf(replies.line("command.spawn.usage", sender))
        val plain = arguments.without(rest, PROFILE)
        val id =
            plain.firstOrNull()?.let(arguments::speciesId)
                ?: return listOf(replies.line("command.spawn.usage", sender))
        val species =
            actions.species().firstOrNull { it.id == id }
                ?: return listOf(replies.line("command.spawn.unknown", sender, "species" to id.toString()))
        var breed: String? = null
        val genes = LinkedHashMap<String, Double>()
        for (token in plain.drop(1)) {
            if ('=' in token) {
                val refusal = gene(token, species, id, genes, sender) ?: continue
                return listOf(refusal)
            }
            if (breed != null) return listOf(replies.line("command.spawn.unexpected", sender, "token" to token))
            breed = token
        }
        val location =
            at ?: (sender as? Player)?.location ?: return listOf(replies.line("command.spawn.console", sender))
        return actions.spawn(id, breed, genes, profile, location, sender)
    }

    private fun profile(raw: List<String>): String? {
        val index = raw.indexOf(PROFILE)
        return when {
            index < 0 -> "legacy"
            index != raw.lastIndexOf(PROFILE) -> null
            else -> raw.getOrNull(index + 1)?.takeUnless { it.isBlank() || it == AT }
        }
    }

    /** Adds one `name=value` argument to [genes]; returns the line that refuses it, or null when it is taken. */
    private fun gene(
        token: String,
        species: CompiledSpecies,
        id: NamespacedId,
        genes: MutableMap<String, Double>,
        sender: CommandSender,
    ): String? {
        val name = token.substringBefore('=')
        val range = species.genes[name] as? GeneSpec.Range
        val value = range?.let { arguments.geneValue(token.substringAfter('='), it) }
        return when {
            species.genes[name] == null -> {
                replies.line("command.spawn.noGene", sender, "species" to id.toString(), "gene" to name)
            }

            range == null -> {
                replies.line("command.spawn.alleles", sender, "gene" to name)
            }

            value == null -> {
                val key = if (range.isDuration) "command.spawn.numberOrDuration" else "command.spawn.number"
                replies.line(key, sender, "gene" to name)
            }

            value !in range.min..range.max -> {
                replies.line(
                    "command.spawn.range",
                    sender,
                    "gene" to name,
                    "min" to range.min.toString(),
                    "max" to range.max.toString(),
                    "value" to value.toString(),
                )
            }

            else -> {
                genes[name] = value
                null
            }
        }
    }
}
