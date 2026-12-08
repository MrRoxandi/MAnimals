package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.engine.config.MiniMessageStyle
import dev.roxandi.manimals.engine.config.Severity
import dev.roxandi.manimals.engine.config.format
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.TabCompleter

/**
 * `/ma reload` builds a new content snapshot and keeps the old one on an error; `/ma validate` runs the same pipeline
 * without publishing. Both show every diagnostic, warnings included, to the sender.
 */
public class MaCommand(
    private val reload: () -> LoadReport,
    private val validate: () -> LoadReport,
    private val revision: () -> Long,
) : CommandExecutor,
    TabCompleter {
    public override fun onCommand(
        sender: CommandSender,
        command: Command,
        label: String,
        args: Array<out String>,
    ): Boolean {
        handle(args.toList()).forEach { sender.sendMessage(MiniMessage.miniMessage().deserialize(it)) }
        return true
    }

    public override fun onTabComplete(
        sender: CommandSender,
        command: Command,
        alias: String,
        args: Array<out String>,
    ): List<String> =
        if (args.size <= 1) {
            SUBCOMMANDS.filter { it.startsWith(args.firstOrNull().orEmpty()) }
        } else {
            emptyList()
        }

    /** The lines of one command; MiniMessage markup is already escaped by the report. */
    public fun handle(args: List<String>): List<String> =
        when (args.firstOrNull()) {
            "reload" -> {
                report(
                    reload(),
                    "content revision ${revision()} published",
                    "content is not reloaded; revision ${revision()} stays",
                )
            }

            "validate" -> {
                report(validate(), "content is valid", "content is not valid")
            }

            else -> {
                listOf("MAnimals: /ma <reload|validate>")
            }
        }

    private fun report(
        result: LoadReport,
        success: String,
        failure: String,
    ): List<String> {
        val warnings = result.diagnostics.count { it.severity == Severity.WARNING }
        val headline =
            if (result.failed) {
                failure
            } else {
                "$success (${result.diagnostics.size - warnings} errors, $warnings warnings)"
            }
        return listOf("MAnimals: $headline") + format(result.diagnostics, MiniMessageStyle)
    }

    private companion object {
        private val SUBCOMMANDS = listOf("reload", "validate")
    }
}
