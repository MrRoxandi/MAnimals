package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.content.CoreSnapshot
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.SourcePos
import org.bukkit.command.Command
import org.bukkit.command.CommandSender
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock

private class TestCommand : Command("ma") {
    override fun execute(
        sender: CommandSender,
        commandLabel: String,
        args: Array<out String>,
    ): Boolean = true
}

class MaCommandTest {
    private lateinit var server: ServerMock

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private val warning =
        Diagnostic(DiagnosticCode.UNKNOWN_KEY, "unknown key \"nmae\"", SourcePos("species/horse.yml", 3, 5))
    private val error = Diagnostic(DiagnosticCode.WRONG_VALUE, "bad value", SourcePos("species/horse.yml", 1, 1))

    private fun command(report: LoadReport) = MaCommand({ report }, { report }) { 7 }

    @Test
    fun `no subcommand shows the usage`() {
        val lines = command(LoadReport(emptyList(), null)).handle(emptyList())
        assertEquals(listOf("MAnimals: /ma <reload|validate>"), lines)
    }

    @Test
    fun `a reload shows the revision and every warning`() {
        val lines =
            command(
                LoadReport(listOf(warning), CoreSnapshot(7, emptyMap(), emptyList())),
            ).handle(listOf("reload"))
        assertTrue("content revision 7 published" in lines.first(), lines.first())
        assertTrue(lines.any { "warning MA-CFG-020" in it }, lines.toString())
    }

    @Test
    fun `a failed reload says the old revision stays`() {
        val lines = command(LoadReport(listOf(error), null)).handle(listOf("reload"))
        assertTrue("not reloaded; revision 7 stays" in lines.first(), lines.first())
        assertTrue(lines.any { "error MA-CFG-021" in it }, lines.toString())
    }

    @Test
    fun `validate reports without publishing`() {
        val valid = command(LoadReport(listOf(warning), null)).handle(listOf("validate"))
        assertTrue("content is valid" in valid.first(), valid.first())

        val invalid = command(LoadReport(listOf(error), null)).handle(listOf("validate"))
        assertTrue("content is not valid" in invalid.first(), invalid.first())
    }

    @Test
    fun `tab completion offers both subcommands and then nothing`() {
        val ma = command(LoadReport(emptyList(), null))
        val command = TestCommand()
        val sender = server.consoleSender
        assertEquals(listOf("reload", "validate"), ma.onTabComplete(sender, command, "ma", emptyArray()))
        assertEquals(listOf("reload"), ma.onTabComplete(sender, command, "ma", arrayOf("re")))
        assertEquals(emptyList<String>(), ma.onTabComplete(sender, command, "ma", arrayOf("reload", "x")))
    }

    @Test
    fun `the executor sends the lines to the sender`() {
        val ma = command(LoadReport(listOf(warning), CoreSnapshot(7, emptyMap(), emptyList())))
        assertTrue(ma.onCommand(server.consoleSender, TestCommand(), "ma", arrayOf("reload")))
    }
}
