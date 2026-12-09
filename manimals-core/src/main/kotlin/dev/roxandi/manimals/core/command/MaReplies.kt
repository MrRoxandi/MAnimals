package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.i18n.Localization
import dev.roxandi.manimals.core.simulation.LodStatus
import dev.roxandi.manimals.engine.config.MiniMessageStyle
import dev.roxandi.manimals.engine.config.Severity
import dev.roxandi.manimals.engine.config.format
import org.bukkit.command.CommandSender
import java.util.Locale

/** The lines of one `/ma` command in the language of the sender; the report escapes the MiniMessage markup. */
internal class MaReplies(
    private val lang: () -> Localization,
) {
    fun line(
        key: String,
        sender: CommandSender,
        vararg values: Pair<String, String>,
    ): String = lang().line(key, sender, values.toMap())

    fun usage(sender: CommandSender): List<String> = lang().lines("command.usage", sender)

    fun noTarget(sender: CommandSender): List<String> = listOf(line("command.noTarget", sender))

    fun noBehavior(sender: CommandSender): List<String> = listOf(line("command.noBehavior", sender))

    fun denied(
        permission: String,
        sender: CommandSender,
    ): List<String> = listOf(line("command.denied", sender, "permission" to permission))

    fun report(
        result: LoadReport,
        success: String,
        failure: String,
        sender: CommandSender,
        values: Map<String, String> = emptyMap(),
    ): List<String> = reportLines(result, lang().line(success, sender, values), lang().line(failure, sender, values))

    /** The lines of `/ma debug lod`: the animals by level, then what the last server tick served and spent. */
    fun lod(
        status: LodStatus,
        sender: CommandSender,
    ): List<String> {
        val counts = Lod.entries.joinToString(", ") { "${it.name.lowercase()} ${status.counts[it] ?: 0}" }
        val spent = String.format(Locale.ROOT, "%.2f", status.millis)
        val budget = String.format(Locale.ROOT, "%.1f", status.budget.maxMillis)
        return listOf(
            line("command.debug.lod.counts", sender, "counts" to counts),
            line(
                "command.debug.lod.tick",
                sender,
                "served" to status.served.toString(),
                "millis" to spent,
                "budget" to budget,
                "max" to status.budget.maxAnimals.toString(),
            ),
        )
    }
}

/**
 * The lines of a load report; `/ma reload` and `/ma validate` show the same. [success] and [failure] are already in
 * the language of the sender; the note about the schemas is technical and stays in English.
 */
internal fun reportLines(
    result: LoadReport,
    success: String,
    failure: String,
): List<String> {
    val warnings = result.diagnostics.count { it.severity == Severity.WARNING }
    val errors = result.diagnostics.size - warnings
    val headline = if (result.failed) failure else "$success ($errors errors, $warnings warnings)"
    val note =
        if (result.keysChecked) {
            emptyList()
        } else {
            listOf("MAnimals: no section schemas are registered yet; content keys are not checked")
        }
    return listOf("MAnimals: $headline") + note + format(result.diagnostics, MiniMessageStyle)
}
