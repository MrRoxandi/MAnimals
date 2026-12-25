package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.BodyWorld
import dev.roxandi.manimals.core.behavior.RecordedEffects
import dev.roxandi.manimals.core.behavior.ThreadsOfTest
import dev.roxandi.manimals.testkit.SeededRandom
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

@Tag("R-GEN-03")
class PedigreeWiringTest {
    @TempDir
    lateinit var root: Path

    private var server: ServerMock? = null

    @AfterEach
    fun tearDown() {
        if (server != null) MockBukkit.unmock()
    }

    private fun core(logs: MutableList<String> = mutableListOf()): MAnimalsCore {
        val mock = MockBukkit.mock().also { server = it }
        val plugin = MockBukkit.createMockPlugin("MAnimals")
        BodyWorld(mock).also(mock::addWorld)
        return MAnimalsCore(plugin, root, SeededRandom(1), { _, _ -> }, effects = RecordedEffects(ThreadsOfTest())) {
            logs += it
        }
    }

    @Test
    fun `the core opens the configured database, serves the pedigree and closes it on disable`() {
        Files.writeString(
            root.resolve("config.yml"),
            """
            db:
              file: farm/pedigree.db
            """.trimIndent(),
        )
        val core = core()
        core.onLoad(emptyList())
        core.onEnable()
        assertEquals(DatabaseSettings(file = "farm/pedigree.db"), core.pedigree()?.let { core.snapshot()?.db })
        val pedigree = checkNotNull(core.pedigree())
        val child = UUID.randomUUID()
        pedigree.birth(child, null, null, NamespacedId.of("horse"), "arab", tick = 1)
        pedigree.note(child, tick = 2, JournalKind.NOTE, "kept")
        core.onDisable()
        assertNull(core.pedigree())
        assertTrue(Files.isRegularFile(root.resolve("farm/pedigree.db")))

        val reopened = checkNotNull(Database.open(DatabaseSettings(file = "farm/pedigree.db"), root))
        assertEquals("born manimals:horse arab", SqlPedigree(reopened).journal(child).first().detail)
        assertEquals(listOf(JournalKind.BIRTH, JournalKind.NOTE), SqlPedigree(reopened).journal(child).map { it.kind })
        reopened.close()
    }

    @Test
    fun `without a database the plugin still enables and has no pedigree`() {
        Files.writeString(
            root.resolve("config.yml"),
            """
            db:
              type: mariadb
              port: 1
              host: 127.0.0.1
            """.trimIndent(),
        )
        val logs = mutableListOf<String>()
        val core = core(logs)
        core.onLoad(emptyList())
        core.onEnable()
        assertNull(core.pedigree())
        assertTrue(logs.any { it.startsWith("MAnimals: the database is off") }, logs.toString())
        core.onDisable()
    }

    @Test
    fun `a wrong db section is reported without opening another database`() {
        Files.writeString(
            root.resolve("config.yml"),
            """
            db:
              type: postgres
            """.trimIndent(),
        )
        val logs = mutableListOf<String>()
        val core = core(logs)
        core.onLoad(emptyList())
        assertThrows(IllegalStateException::class.java) { core.onEnable() }
        assertNull(core.pedigree())
        assertTrue(logs.any { "db.type is sqlite, mariadb or postgresql" in it }, logs.toString())
        core.onDisable()
        assertFalse(Files.exists(root.resolve("manimals.db")))
    }

    @Test
    fun `a failed first content load cannot redirect writes to the default database`() {
        Files.writeString(root.resolve("config.yml"), "db: {file: farm.db}\nconstants: [")
        val core = core()
        core.onLoad(emptyList())
        assertThrows(IllegalStateException::class.java) { core.onEnable() }
        core.onDisable()
        assertFalse(Files.exists(root.resolve("manimals.db")))
    }
}
