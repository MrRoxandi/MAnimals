package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.content.exportReference
import dev.roxandi.manimals.core.content.exportSchemas
import dev.roxandi.manimals.core.content.extractLanguage
import dev.roxandi.manimals.core.content.key
import dev.roxandi.manimals.core.content.newSpecies
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.command.CommandSender
import java.io.IOException

internal val TOOL_COMMANDS = listOf("schema", "docs", "new", "lang", "preview")
private const val STARTER_ARGUMENTS = 4

internal class MaTools(
    private val core: MAnimalsCore,
) {
    private val replies = MaReplies { core.localization }

    private fun isStarter(
        sub: String,
        args: List<String>,
    ): Boolean {
        if (sub != "new" || args.size != STARTER_ARGUMENTS) return false
        return args[0] == "species" && args[2] == "--from"
    }

    fun run(
        sub: String,
        args: List<String>,
        sender: CommandSender,
    ): List<String> {
        fun message(
            key: String,
            detail: String = "",
        ) = listOf(replies.line("command.tools.$key", sender, "detail" to MiniMessage.miniMessage().escapeTags(detail)))
        return try {
            when {
                sub == "schema" && args == listOf("export") -> {
                    exportSchemas(core.contentRoot, core.schemas)
                    message("saved", ".schema/")
                }

                sub == "docs" && args == listOf("export") -> {
                    exportReference(core.contentRoot, core.registries, core.modules.all().map { it.id.key() })
                    message("saved", "docs/dsl.md")
                }

                sub == "lang" && args == listOf("extract") -> {
                    message("extracted", extractLanguage(core.contentRoot, core.localization).toString())
                }

                isStarter(sub, args) -> {
                    val id = args[1].removePrefix("manimals:")
                    newSpecies(core.contentRoot, core.snapshot()?.files.orEmpty(), id, args.last())
                    message("saved", "species/$id.yml")
                }

                sub == "preview" -> {
                    if (args.size <= 1) preview(sender, args.firstOrNull()) else message("usage")
                }

                else -> {
                    message("usage")
                }
            }
        } catch (e: IOException) {
            message("failed", e.message.orEmpty())
        } catch (e: IllegalArgumentException) {
            message("failed", e.message.orEmpty())
        }
    }

    private fun preview(
        sender: CommandSender,
        requested: String?,
    ): List<String> {
        val report = core.validate()
        val lines = replies.report(report, "command.validate.ok", "command.validate.failed", sender)
        if (report.failed) return lines
        val live = core.snapshot()?.species.orEmpty()
        val details =
            (live.keys + report.candidates.keys)
                .sorted()
                .filter { requested == null || requested == it.path || requested == it.value }
                .map { id ->
                    val spec = report.candidates[id]
                    val prefix = if (id in live) "=" else "+"
                    if (spec == null) {
                        "- $id"
                    } else {
                        val stages = spec.stages.joinToString { it.name }
                        val detail = "${spec.body}, ${spec.movement}, stages=[$stages], templates=${spec.templates}"
                        "$prefix $id: ${MiniMessage.miniMessage().escapeTags(detail)}"
                    }
                }
        return lines + details.ifEmpty { listOf(replies.line("command.tools.empty", sender)) }
    }
}
