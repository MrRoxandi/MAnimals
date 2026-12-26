package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.StoredAnimal
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.testcontainers.containers.MariaDBContainer
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Testcontainers
import java.nio.file.Path
import java.util.UUID

@Tag("db")
@Testcontainers(disabledWithoutDocker = true)
class ServerDatabaseTest {
    @TempDir
    lateinit var folder: Path

    @Test
    fun `migrations and the pedigree work on MariaDB`() {
        MariaDBContainer<Nothing>("mariadb:11.4").use { server ->
            server.start()
            verify(
                DatabaseSettings(
                    type = DatabaseType.MARIADB,
                    host = server.host,
                    port = server.firstMappedPort,
                    name = server.databaseName,
                    user = server.username,
                    password = server.password,
                ),
            )
        }
    }

    @Test
    fun `migrations and the pedigree work on PostgreSQL`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { server ->
            server.start()
            verify(
                DatabaseSettings(
                    type = DatabaseType.POSTGRESQL,
                    host = server.host,
                    port = server.firstMappedPort,
                    name = server.databaseName,
                    user = server.username,
                    password = server.password,
                ),
            )
        }
    }

    private fun verify(settings: DatabaseSettings) {
        checkNotNull(Database.open(settings, folder, migrations = Migrator.ALL.take(4))).use(::snapshot)
        val database = checkNotNull(Database.open(settings, folder))
        verifyCompanions(database)
        snapshot(database)
        val pedigree = SqlPedigree(database)
        val s = UUID.randomUUID()
        val d = UUID.randomUUID()
        val child = UUID.randomUUID()
        val index = SqlOwnerIndex(database)
        val entry = OwnedAnimal(child, s, NamespacedId.of("horse"), null, null, 0.0, 0.0, 0.0, 1)
        index.put(entry)
        index.position(entry.copy(owner = d, since = 5))
        assertEquals(listOf(entry.copy(owner = d, since = 5)), index.of(d))
        val plan = ownerPlan(settings, folder, d)
        assertTrue(plan.isNotBlank())
        println("${settings.type}: $plan")
        pedigree.birth(s, null, null, NamespacedId.of("horse"), null, tick = 1)
        pedigree.birth(d, null, null, NamespacedId.of("horse"), null, tick = 2)
        pedigree.birth(child, s, d, NamespacedId.of("horse"), null, tick = 3)
        pedigree.note(child, tick = 4, JournalKind.NOTE, "first")
        // Opening again applies no migration twice and keeps the rows.
        database.close()
        val reopened = checkNotNull(Database.open(settings, folder))
        val again = SqlPedigree(reopened)
        assertEquals(s to d, again.parents(child)?.let { it.sire to it.dam })
        assertEquals(listOf(JournalKind.BIRTH, JournalKind.NOTE), again.journal(child).map { it.kind })
        assertEquals(0.0, again.inbreeding(s, d), 0.0)
        reopened.read {
            exec("DROP TABLE stored_animals")
            exec("DELETE FROM schema_version WHERE version > 2")
            if (settings.type == DatabaseType.MARIADB) {
                exec("DELETE FROM schema_version WHERE version = 2")
                exec("ALTER TABLE owners_index DROP COLUMN z")
            }
        }
        reopened.close()
        checkNotNull(Database.open(settings, folder)).use {
            snapshot(it)
            it.read { exec("SELECT species, name, world, x, y, z FROM owners_index") }
        }
    }

    private fun snapshot(database: Database) {
        val table = SqlStoredAnimals(database)
        val token = UUID.randomUUID()
        val data = byteArrayOf(0, -1, 1, 0)
        assertTrue(table.put(StoredAnimal(token, token, NamespacedId.of("horse"), null, data, 1)))
        assertArrayEquals(data, table.get(token)?.data)
    }
}
