package dev.roxandi.manimals.engine.config

import dev.roxandi.quill.core.Code
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReportTest {
    private fun found(
        file: String,
        line: Int,
        column: Int = 1,
        message: String = "text",
        hint: String? = null,
        code: Code = DiagnosticCode.WRONG_VALUE,
    ) = Diagnostic(code, message, SourcePos(file, line, column), hint)

    private val plain =
        object : ReportStyle {
            override fun colored(
                severity: Severity,
                text: String,
            ) = text
        }

    @Test
    fun `report — sorted by file, line and column, without repeats`() {
        val report =
            format(
                listOf(
                    found("b.yml", 1),
                    found("a.yml", 10),
                    found("a.yml", 2, 5),
                    found("a.yml", 2, 3),
                    found("b.yml", 1),
                ),
                plain,
            )

        assertEquals(
            listOf("a.yml:2:3", "a.yml:2:5", "a.yml:10:1", "b.yml:1:1").map { "$it: error QL-CFG-021 text" },
            report,
        )
    }

    @Test
    fun `console — red errors, yellow warnings and the hint`() {
        val report =
            format(
                listOf(
                    found("a.yml", 1),
                    found("a.yml", 2, hint = "did you mean \"decay\"?", code = DiagnosticCode.UNKNOWN_KEY),
                ),
                AnsiStyle,
            )

        assertEquals(
            listOf(
                "a.yml:1:1: \u001B[31merror QL-CFG-021\u001B[0m text",
                "a.yml:2:1: \u001B[33mwarning QL-CFG-020\u001B[0m text (did you mean \"decay\"?)",
            ),
            report,
        )
    }

    @Test
    fun `chat — config text cannot add tags`() {
        val report =
            format(
                listOf(
                    found("<a>.yml", 1, message = """key "<click:run_command:/op me>" \<b>""", hint = "<red>"),
                    found("b.yml", 1, code = DiagnosticCode.UNKNOWN_KEY),
                ),
                MiniMessageStyle,
            )

        assertEquals(
            listOf(
                """\<a>.yml:1:1: <red>error QL-CFG-021</red> key "\<click:run_command:/op me>" \\\<b> (\<red>)""",
                "b.yml:1:1: <yellow>warning QL-CFG-020</yellow> text",
            ),
            report,
        )
    }

    @Test
    fun `control characters and legacy colours of a config — removed`() {
        val report = format(listOf(found("a.yml", 1, message = "a\u001B[2J\nb\u00A7c")), plain)

        assertEquals(listOf("a.yml:1:1: error QL-CFG-021 a?[2J?b?c"), report)
    }
}
