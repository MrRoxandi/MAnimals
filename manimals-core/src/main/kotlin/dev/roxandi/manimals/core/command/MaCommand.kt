package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.engine.config.MiniMessageStyle
import dev.roxandi.manimals.engine.config.Severity
import dev.roxandi.manimals.engine.config.format
import io.papermc.paper.command.brigadier.BasicCommand
import io.papermc.paper.command.brigadier.CommandSourceStack
import net.kyori.adventure.text.minimessage.MiniMessage

/**
 * `/ma reload` builds a new content snapshot and keeps the old one on an error; `/ma validate` runs the same pipeline
 * without publishing. Both show every diagnostic, warnings included, to the sender.
 */
public class MaCommand(
    private val reload: () -> LoadReport,
    private val validate: () -> LoadReport,
    private val revision: () -> Long,
) : BasicCommand {
    public override fun execute(
        source: CommandSourceStack,
        args: Array<out String>,
    ) {
        handle(args.toList()).forEach { source.sender.sendMessage(MiniMessage.miniMessage().deserialize(it)) }
    }

    public override fun suggest(
        source: CommandSourceStack,
        args: Array<out String>,
    ): Collection<String> =
        if (args.size <= 1) {
            SUBCOMMANDS.filter { it.startsWith(args.firstOrNull().orEmpty()) }
        } else {
            emptyList()
        }

    public override fun permission(): String = "manimals.admin"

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
        val note =
            if (result.keysChecked) {
                emptyList()
            } else {
                listOf("MAnimals: no section schemas are registered yet; content keys are not checked")
            }
        return listOf("MAnimals: $headline") + note + format(result.diagnostics, MiniMessageStyle)
    }

    private companion object {
        private val SUBCOMMANDS = listOf("reload", "validate")
    }
}
