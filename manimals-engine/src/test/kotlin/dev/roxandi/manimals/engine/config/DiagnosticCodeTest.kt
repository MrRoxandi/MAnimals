package dev.roxandi.manimals.engine.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.io.path.readText

private val ROW = Regex("""(?m)^\| `(MA-[A-Z]+-\d{3})` \| (error|warning) \|""")

class DiagnosticCodeTest {
    @Test
    fun `codes — the same as the table of DSL md`() {
        val file = Path("../docs/DSL.md")
        // TODO(Q-39): the file is internal and not in the repository, so a checkout without it skips this test.
        assumeTrue(file.exists(), "no docs/DSL.md here")
        val table = ROW.findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2] }.toList()

        val codes = DiagnosticCode.entries.map { it.id to it.severity.name.lowercase() }

        assertEquals(table.sortedBy { it.first }, codes.sortedBy { it.first })
    }
}
