package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.core.MAnimalsCore
import org.bukkit.Server
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

/** The command handlers shared by the Cloud routes and programmatic callers. */
public class MaCommands(
    core: MAnimalsCore,
    server: Server,
    store: (Animal, Player, (Boolean) -> Unit) -> Unit = { animal, player, done ->
        done(core.storage()?.store(animal, player) != null)
    },
) {
    private val command = MaCommand(CoreMaActions(core), server, { core.localization })
    private val animals = AnimalsCommand(core, server, store) { core.localization }
    private val companions = CompanionCommands(core, server)

    /** The lines of `/animals` for [sender]. */
    public fun animals(
        sender: CommandSender,
        args: List<String>,
    ): List<String> = companions.handle(sender, args) ?: animals.handle(sender, args)

    public fun handle(
        sender: CommandSender,
        line: String,
    ): List<String> = command.handle(sender, split(line))

    internal fun handle(
        sender: CommandSender,
        args: List<String>,
    ): List<String> = command.handle(sender, args, checkPermissions = args.first() == "help")

    public fun suggest(
        sender: CommandSender,
        line: String,
    ): List<String> = command.suggest(sender, split(line))

    public fun suggest(
        sender: CommandSender,
        args: List<String>,
    ): List<String> = command.suggest(sender, args)
}

/** The arguments of one command; a quoted piece stays together. A trailing space starts a new empty argument. */
internal fun split(line: String): List<String> {
    val result = ArrayList<String>()
    val current = StringBuilder()
    var quoted = false
    line.forEach { char ->
        when {
            char == '"' -> {
                quoted = !quoted
            }

            char.isWhitespace() && !quoted -> {
                if (current.isNotEmpty()) {
                    result += current.toString()
                    current.clear()
                }
            }

            else -> {
                current.append(char)
            }
        }
    }
    if (current.isNotEmpty()) result += current.toString()
    val trailing = line.isNotEmpty() && line.last().isWhitespace() && !quoted
    if (trailing && result.isNotEmpty()) result += ""
    return result
}
