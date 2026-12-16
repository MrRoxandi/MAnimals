package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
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

    private fun index(): SqlOwnerIndex {
        val open = checkNotNull(Database.open(DatabaseSettings(), folder))
        database = open
        return SqlOwnerIndex(open)
    }

    private val owner = UUID(0, 1)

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
    fun `an entry without a world or a readable species is kept without it or skipped`() {
        val index = index()
        index.put(entry(1).copy(world = null))
        assertNull(index.get(UUID(1, 1))?.world)
        checkNotNull(database).write {
            exec(
                "INSERT INTO owners_index (animal, owner, since_tick, species) VALUES ('${UUID(
                    1,
                    7,
                )}', '$owner', 1, '')",
            )
        }
        assertNull(index.get(UUID(1, 7)))
    }
}
