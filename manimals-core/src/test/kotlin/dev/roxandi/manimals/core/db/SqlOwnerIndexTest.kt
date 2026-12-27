package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.UUID

@Tag("R-OWN-05")
class SqlOwnerIndexTest {
    @TempDir
    lateinit var folder: Path

    private var database: Database? = null

    @AfterEach
    fun close() {
        database?.close()
    }

    private fun index(settings: DatabaseSettings = DatabaseSettings()): SqlOwnerIndex {
        val open = checkNotNull(Database.open(settings, folder))
        database = open
        return SqlOwnerIndex(open)
    }

    private val owner = UUID(0, 1)

    private fun restart(): SqlOwnerIndex {
        checkNotNull(database).close()
        return index()
    }

    private fun failUpdates() {
        checkNotNull(database).read {
            exec("CREATE TRIGGER offline BEFORE UPDATE ON owners_index BEGIN SELECT RAISE(FAIL, 'offline'); END")
        }
    }

    @Test
    fun `restart refuses a false empty collection until a failed transfer and rename commit`() {
        val index = index()
        index.put(entry(1))
        index.put(entry(2))
        failUpdates()
        val transfer = entry(1, since = 17).copy(owner = UUID(0, 2))
        val renamed = entry(2, "Hazel").copy(world = null)
        index.put(transfer)
        index.position(renamed.copy(since = 300))
        val reopened = restart()
        assertTrue(runCatching { reopened.of(transfer.owner) }.isFailure)
        assertFalse(reopened.available())
        checkNotNull(database).read { exec("DROP TRIGGER offline") }
        assertTrue("pending=2" in reopened.evidence(transfer.id))
        assertTrue("STALE" in reopened.evidence(transfer.id))
        assertFalse(reopened.available())
        assertEquals(listOf(transfer), reopened.of(transfer.owner))
        assertTrue(reopened.available())
        assertTrue("pending=0" in reopened.evidence(transfer.id))
        assertEquals(listOf(renamed), restart().of(owner))
    }

    @Test
    fun `a newer owner before the first read supersedes a pending transfer across restarts`() {
        val index = index()
        index.put(entry(1))
        failUpdates()
        index.put(entry(1).copy(owner = UUID(0, 2)))
        val reopened = restart()
        checkNotNull(database).read { exec("DROP TRIGGER offline") }
        val newest = entry(1, "Newest", 55).copy(owner = UUID(0, 3))
        reopened.put(newest)
        assertEquals(newest, restart().get(newest.id))
    }

    @Test
    fun `a later name update retains the pending transfer date after restart`() {
        val index = index()
        index.put(entry(1))
        failUpdates()
        val transfer = entry(1, since = 17).copy(owner = UUID(0, 2))
        index.put(transfer)
        index.position(transfer.copy(name = "Hazel", since = 99))
        val reopened = restart()
        checkNotNull(database).read { exec("DROP TRIGGER offline") }
        assertEquals(transfer.copy(name = "Hazel"), reopened.get(transfer.id))
    }

    @Test
    fun `a bind back to the original owner after a failed transfer starts a new ownership period`() {
        val index = index()
        index.put(entry(1))
        failUpdates()
        index.put(entry(1, since = 17).copy(owner = UUID(0, 2)))
        val latest = entry(1, since = 99)
        index.position(latest)
        val reopened = restart()
        checkNotNull(database).read { exec("DROP TRIGGER offline") }
        assertEquals(latest, reopened.get(latest.id))
    }

    @Test
    fun `a different database cannot consume pending changes`() {
        val index = index()
        index.put(entry(1))
        failUpdates()
        val transfer = entry(1).copy(owner = UUID(0, 2))
        index.put(transfer)
        checkNotNull(database).close()
        val other = index(DatabaseSettings(file = "other.db"))
        assertTrue(runCatching { other.of(transfer.owner) }.isFailure)
        assertFalse(other.available())
        val original = restart()
        checkNotNull(database).read { exec("DROP TRIGGER offline") }
        assertEquals(transfer, original.get(transfer.id))
    }

    @Test
    fun `a silently ignored retry cannot confirm a transfer or discard its replacement`() {
        val index = index()
        index.put(entry(1))
        failUpdates()
        index.put(entry(1).copy(owner = UUID(0, 2)))
        val retry = restart()
        val latest = entry(1, "Last", 61).copy(owner = UUID(0, 3))
        retry.put(latest)
        checkNotNull(database).read {
            exec("DROP TRIGGER offline")
            exec("CREATE TRIGGER offline BEFORE UPDATE ON owners_index BEGIN SELECT RAISE(IGNORE); END")
        }
        assertTrue(runCatching { retry.of(latest.owner) }.isFailure)
        assertFalse(retry.available())
        val reopened = restart()
        checkNotNull(database).read { exec("DROP TRIGGER offline") }
        assertEquals(listOf(latest), reopened.of(latest.owner))
    }

    private fun terminalDeath(animal: OwnedAnimal) {
        val db = checkNotNull(database)
        db.read {
            exec("DROP TRIGGER offline")
            val terminal = PetRow(animal.id, owner, animal.species, "pet", state = PetState.DECEASED)
            assertTrue(SqlCompanions(db).replace(null, terminal))
            applyChange(OwnerChange(animal.id), true)
        }
    }

    @Test
    fun `a position replacing a failed journal record also respects terminal death`() {
        val index = index()
        val animal = entry(1)
        index.put(animal)
        failUpdates()
        index.position(animal)
        terminalDeath(animal)
        index.position(animal.copy(x = 8.0))
        assertNull(index.get(animal.id))
    }

    @Test
    fun `restart never replays a position over a committed terminal companion deletion`() {
        val index = index()
        val animal = entry(1)
        index.put(animal)
        index.put(entry(2))
        failUpdates()
        index.position(animal.copy(x = 55.0))
        index.position(entry(2, "Hazel"))
        terminalDeath(animal)
        assertFalse(index.available())
        assertEquals(listOf(entry(2, "Hazel")), restart().of(owner))
        assertNull(restart().get(animal.id))
    }

    @Test
    fun `a failed removal survives restart without dropping an unrelated owner row`() {
        val index = index()
        index.put(entry(1))
        index.put(entry(2))
        checkNotNull(database).read {
            exec("CREATE TRIGGER offline BEFORE DELETE ON owners_index BEGIN SELECT RAISE(FAIL, 'offline'); END")
        }
        index.remove(entry(1).id)
        val reopened = restart()
        checkNotNull(database).read { exec("DROP TRIGGER offline") }
        assertEquals(listOf(entry(2)), reopened.of(owner))
    }

    @Test
    fun `damaged recovery data blocks reads and remains available for repair`() {
        val index = index()
        index.put(entry(1))
        failUpdates()
        index.put(entry(1).copy(owner = UUID(0, 2)))
        checkNotNull(database).close()
        val file = Files.walk(folder).use { paths -> paths.filter { it.toString().endsWith(".pending") }.findFirst() }
        assertTrue(file.isPresent)
        val bytes = Files.readAllBytes(file.get())
        bytes[bytes.lastIndex] = (bytes.last() + 1).toByte()
        Files.write(file.get(), bytes)
        val reopened = index()
        checkNotNull(database).read { exec("DROP TRIGGER offline") }
        assertTrue(runCatching { reopened.of(owner) }.isFailure)
        assertFalse(reopened.available())
        assertTrue(Files.exists(file.get()))
    }

    @Test
    fun `failed transfer is retried before a read and never replaces an even newer change`() {
        val index = index()
        val db = checkNotNull(database)
        index.put(entry(1))
        failUpdates()
        val next = entry(1, since = 12).copy(owner = UUID(0, 3))
        index.put(next)
        db.read { exec("DROP TRIGGER offline") }
        assertFalse(index.available())
        assertEquals(listOf(next), index.of(next.owner))
        assertTrue(index.available())
        index.remove(next.id)
        assertTrue(index.of(next.owner).isEmpty())
    }

    @Test
    fun `SQLite uses the owner index`() {
        val index = index()
        index.put(entry(1))
        assertEquals(1, index.of(owner).size)
        assertTrue(ownerPlan(DatabaseSettings(), folder, owner).contains("owners_index_owner"))
    }

    @Test
    fun `reconciliation replaces a stale owner without inheriting their ownership date`() {
        val index = index()
        index.put(entry(1))
        val actual = entry(1, since = 27).copy(owner = UUID(8, 9))
        index.position(actual)
        assertEquals(emptyList<OwnedAnimal>(), index.of(owner))
        assertEquals(actual, index.get(actual.id))
    }

    private fun entry(
        id: Long,
        name: String? = null,
        since: Long = id,
    ) = OwnedAnimal(UUID(1, id), owner, NamespacedId.of("horse"), name, UUID(2, 2), 1.5, 64.0, -3.5, since)

    @Test
    fun `an entry is stored with its position and read back by owner and by animal`() {
        val index = index()
        index.put(entry(2, "Second"))
        index.put(entry(1))
        assertEquals(listOf(entry(1), entry(2, "Second")), index.of(owner))
        assertEquals(entry(2, "Second"), index.get(UUID(1, 2)))
        assertEquals(emptyList<OwnedAnimal>(), index.of(UUID(9, 9)))
    }

    @Test
    fun `position batches queue behind a blocked writer and retain the ownership date`() {
        val index = index()
        val row = entry(1)
        index.put(row)
        val gate = java.util.concurrent.CountDownLatch(1)
        checkNotNull(database).write { gate.await(10, java.util.concurrent.TimeUnit.SECONDS) }
        try {
            val saves =
                java.util.concurrent.CompletableFuture.runAsync {
                    repeat(100) { index.position(row.copy(x = it.toDouble(), since = 999)) }
                }
            saves.get(2, java.util.concurrent.TimeUnit.SECONDS)
        } finally {
            gate.countDown()
        }
        assertEquals(row.copy(x = 99.0), index.get(row.id))
    }

    @Test
    fun `putting an animal again replaces its entry and removing forgets it`() {
        val index = index()
        index.put(entry(1))
        index.put(entry(1, "Renamed"))
        assertEquals("Renamed", index.get(UUID(1, 1))?.name)
        assertEquals(1, index.of(owner).size)
        index.remove(UUID(1, 1))
        assertNull(index.get(UUID(1, 1)))
    }

    @Test
    fun `a missing world is valid but a malformed row cannot be reported as unowned`() {
        val index = index()
        index.put(entry(1).copy(world = null))
        assertEquals(entry(1).copy(world = null), index.get(UUID(1, 1)))
        checkNotNull(database).write {
            exec(
                "INSERT INTO owners_index (animal, owner, since_tick, species) VALUES ('${UUID(
                    1,
                    7,
                )}', '$owner', 1, '')",
            )
        }
        assertTrue(runCatching { index.get(UUID(1, 7)) }.isFailure)
        assertTrue(runCatching { index.of(owner) }.isFailure)
        index.put(entry(2))
        checkNotNull(database).write {
            exec("UPDATE owners_index SET world = 'broken' WHERE animal = '${entry(2).id}'")
        }
        assertTrue(runCatching { index.get(entry(2).id) }.isFailure)
        assertNull(index.get(entry(3).id))
    }
}

internal fun ownerPlan(
    settings: DatabaseSettings,
    folder: Path,
    owner: UUID,
): String {
    val explain = if (settings.type == DatabaseType.SQLITE) "EXPLAIN QUERY PLAN" else "EXPLAIN"
    val sql = "$explain SELECT * FROM owners_index WHERE owner = ? ORDER BY since_tick"
    return DriverManager.getConnection(settings.url(folder), settings.user, settings.password).use { connection ->
        connection.prepareStatement(sql).use { statement ->
            statement.setString(1, owner.toString())
            statement.executeQuery().use { rows ->
                buildString {
                    while (rows.next()) {
                        for (column in 1..rows.metaData.columnCount) append("${rows.getString(column)} ")
                    }
                }
            }
        }
    }
}
