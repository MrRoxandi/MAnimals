package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.MAnimalsCore
import org.bukkit.Server
import org.bukkit.command.CommandSender

/** The public door of the `/ma` commands for the plugin: Cloud only passes text, the core does the rest. */
public class MaCommands(
    core: MAnimalsCore,
    server: Server,
) {
    private val command = MaCommand(CoreMaActions(core), server, { core.localization })

    public fun handle(
        sender: CommandSender,
        line: String,
    ): List<String> = command.handle(sender, split(line))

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

/**
 * A greedy Cloud argument is the whole text after `ma`, and Cloud replaces that whole text with a suggestion. The
 * player already typed a part of it, so every suggestion repeats that part; Cloud's filter also checks the typed tokens
 * against the suggestion.
 */
internal fun greedySuggestions(
    input: String,
    next: (List<String>) -> List<String>,
): List<String> {
    if (input.isEmpty()) return next(emptyList())
    val prefix = if (input.last().isWhitespace()) input else input.substringBeforeLast(' ', "")
    return next(split(input)).map { prefix + it }
}
