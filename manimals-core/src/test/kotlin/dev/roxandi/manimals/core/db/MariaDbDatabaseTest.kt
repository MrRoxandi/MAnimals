package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.NamespacedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.testcontainers.containers.MariaDBContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.nio.file.Path
import java.util.UUID

// MariaDB runs in Testcontainers with the `db` tag (TESTING.md 3); it is skipped where no Docker is present.
@Tag("db")
@Testcontainers(disabledWithoutDocker = true)
class MariaDbDatabaseTest {
    @TempDir
    lateinit var folder: Path

    @Test
    fun `migrations and the pedigree work on MariaDB`() {
        val settings =
            DatabaseSettings(
                type = DatabaseType.MARIADB,
                host = mariadb.host,
                port = mariadb.getMappedPort(3306),
                name = mariadb.databaseName,
                user = mariadb.username,
                password = mariadb.password,
                pool = 2,
            )
        val database = checkNotNull(Database.open(settings, folder)) { "MariaDB did not open" }
        val pedigree = SqlPedigree(database)
        val s = UUID.randomUUID()
        val d = UUID.randomUUID()
        val child = UUID.randomUUID()
        pedigree.birth(s, null, null, NamespacedId.of("horse"), null, tick = 1)
        pedigree.birth(d, null, null, NamespacedId.of("horse"), null, tick = 2)
        pedigree.birth(child, s, d, NamespacedId.of("horse"), null, tick = 3)
        pedigree.note(child, tick = 4, JournalKind.NOTE, "first")
        // Opening again applies no migration twice and keeps the rows.
        database.close()
        val reopened = checkNotNull(Database.open(settings, folder)) { "MariaDB did not reopen" }
        val again = SqlPedigree(reopened)
        assertEquals(s to d, again.parents(child)?.let { it.sire to it.dam })
        assertEquals(listOf(JournalKind.BIRTH, JournalKind.NOTE), again.journal(child).map { it.kind })
        assertEquals(0.0, again.inbreeding(s, d), 0.0)
        reopened.close()
    }

    private companion object {
        @Container
        @JvmStatic
        val mariadb: MariaDBContainer<*> =
            MariaDBContainer<Nothing>("mariadb:11.4").withDatabaseName("manimals")
    }
}
