package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.MAnimalsCore
import org.bukkit.Server
import org.bukkit.command.CommandSender

/** The public door of the `/ma` commands for the plugin: Cloud only passes text, the core does the rest. */
public class MaCommands(
    core: MAnimalsCore,
    server: Server,
) {
    private val command = MaCommand(CoreMaActions(core), server)

    public fun handle(
        sender: CommandSender,
        line: String,
    ): List<String> = command.handle(sender, split(line))

    public fun suggest(
        sender: CommandSender,
        line: String,
    ): List<String> = command.suggest(sender, split(line))
}

/** The arguments of one command; a quoted piece stays together. */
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
    return result
}
