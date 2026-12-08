package dev.roxandi.manimals.engine.config

/** How a report looks where it is shown. */
interface ReportStyle {
    fun colored(
        severity: Severity,
        text: String,
    ): String

    /** [text] taken from a config, made unable to act as markup. */
    fun escape(text: String): String = text
}

/** The server console. */
object AnsiStyle : ReportStyle {
    override fun colored(
        severity: Severity,
        text: String,
    ): String {
        val color = if (severity == Severity.ERROR) "31" else "33"
        return "\u001B[${color}m$text\u001B[0m"
    }
}

/** The chat: strings in the MiniMessage format. */
object MiniMessageStyle : ReportStyle {
    override fun colored(
        severity: Severity,
        text: String,
    ): String {
        val color = if (severity == Severity.ERROR) "red" else "yellow"
        return "<$color>$text</$color>"
    }

    override fun escape(text: String) = text.replace("\\", "\\\\").replace("<", "\\<")
}

/** One line per diagnostic, in the order of files and lines. A template gives its diagnostics once. */
fun format(
    diagnostics: List<Diagnostic>,
    style: ReportStyle,
): List<String> {
    // Control characters would drive the terminal, and MiniMessage refuses the legacy colour sign.
    fun safe(text: String) = style.escape(text.map { if (it.isISOControl() || it == '§') '?' else it }.joinToString(""))

    return diagnostics
        .distinct()
        .sortedWith(compareBy({ it.source.file }, { it.source.line }, { it.source.column }))
        .map { found ->
            val label = "${found.severity.name.lowercase()} ${found.code.id}"
            val hint = found.hint?.let { " (${safe(it)})" }.orEmpty()
            val place = safe(found.source.toString())
            "$place: ${style.colored(found.severity, label)} ${safe(found.message)}$hint"
        }
}
