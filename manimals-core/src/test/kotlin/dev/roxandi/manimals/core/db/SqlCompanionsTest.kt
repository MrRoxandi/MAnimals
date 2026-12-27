package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.NamespacedId
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID

internal fun verifyCompanions(db: Database) {
    val table = SqlCompanions(db)
    val id = UUID.randomUUID()
    val owner = UUID.randomUUID()
    val row = PetRow(id, owner, NamespacedId.of("cat"), "companion", key = "test:$id")
    // Exceed MariaDB's 65,535-byte BLOB limit and check for silent truncation in lenient mode.
    val data = ByteArray(128 * 1024 + 1) { it.toByte() }
    db.read {
        assertTrue(table.replace(null, row, data))
        assertFalse(table.replace(null, row, data))
        assertEquals(row, table.byKey(checkNotNull(row.key)))
        assertEquals(listOf(row), table.owned(owner))
        assertArrayEquals(data, table.data(id))
        val pending = row.copy(revision = 2, state = PetState.PENDING, character = UUID.randomUUID())
        assertTrue(table.replace(row, pending))
        assertFalse(table.replace(row, row.copy(revision = 3)))
        assertEquals(pending, table.get(id))
        assertArrayEquals(data, table.data(id))
        val updated = data.reversedArray()
        assertTrue(table.replace(pending, row.copy(revision = 3), updated))
        assertArrayEquals(updated, table.data(id))
    }
}

class SqlCompanionsTest {
    @Test
    fun `existing V5 companions remain account owned`(
        @TempDir folder: Path,
    ) {
        val settings = DatabaseSettings()
        val row = PetRow(UUID.randomUUID(), UUID.randomUUID(), NamespacedId.of("cat"), "companion")
        checkNotNull(Database.open(settings, folder, migrations = Migrator.ALL.take(5))).use {
            it.read {
                exec(
                    "INSERT INTO companions (animal, owner, species, profile, revision, ready_at, status) " +
                        "VALUES ('${row.id}', '${row.owner}', 'manimals:cat', 'companion', 1, 0, 'DISMISSED')",
                )
            }
        }
        checkNotNull(Database.open(settings, folder)).use { db ->
            assertEquals(row, db.read { SqlCompanions(db).get(row.id) })
        }
    }

    @Test
    fun `V4 saddles survive upgrade and competing revisions cannot commit twice`(
        @TempDir folder: Path,
    ) {
        val settings = DatabaseSettings()
        val token = UUID.randomUUID()
        checkNotNull(Database.open(settings, folder, migrations = Migrator.ALL.take(4))).use {
            val stored =
                dev.roxandi.manimals.api.StoredAnimal(
                    token,
                    token,
                    NamespacedId.of("horse"),
                    null,
                    byteArrayOf(9),
                    1,
                )
            assertTrue(SqlStoredAnimals(it).put(stored))
        }
        checkNotNull(Database.open(settings, folder)).use {
            verifyCompanions(it)
            assertArrayEquals(byteArrayOf(9), SqlStoredAnimals(it).get(token)?.data)
        }
    }
}
