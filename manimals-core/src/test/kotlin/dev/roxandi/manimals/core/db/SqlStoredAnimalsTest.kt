package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.StoredAnimal
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@Tag("R-OWN-03")
class SqlStoredAnimalsTest {
    @TempDir
    lateinit var folder: Path

    private var database: Database? = null

    @AfterEach
    fun close() {
        database?.close()
    }

    private fun table(): SqlStoredAnimals {
        val open = checkNotNull(Database.open(DatabaseSettings(), folder))
        database = open
        return SqlStoredAnimals(open)
    }

    private val owner = UUID(0, 1)

    private fun entry(
        n: Long,
        name: String? = null,
    ) = StoredAnimal(UUID(1, n), owner, NamespacedId.of("horse"), name, byteArrayOf(1, 2, n.toByte()), n)

    @Test
    fun `a pending spawn survives restart and only one caller can reclaim it`() {
        val first = table()
        val animal = entry(1)
        first.put(animal)
        assertTrue(first.claim(animal.token, null, "first"))
        assertFalse(first.claim(animal.token, null, "copy"))
        assertNull(first.take(animal.token))
        database?.close()
        val second = table()
        assertEquals("first", second.get(animal.token)?.pending)
        assertTrue(second.claim(animal.token, "first", "retry"))
        assertFalse(second.confirm(animal.token, "first"))
        assertArrayEquals(animal.data, second.get(animal.token)?.data)
        assertTrue(second.confirm(animal.token, "retry"))
        assertNull(second.get(animal.token))
    }

    @Test
    fun `an entry keeps its bytes and is listed by owner`() {
        val table = table()
        assertTrue(table.put(entry(2, "Bella")))
        assertTrue(table.put(entry(1)))
        val read = checkNotNull(table.get(UUID(1, 2)))
        assertArrayEquals(byteArrayOf(1, 2, 2), read.data)
        assertEquals("Bella", read.name)
        assertEquals(listOf(UUID(1, 1), UUID(1, 2)), table.of(owner).map { it.token })
        assertEquals(emptyList<StoredAnimal>(), table.of(UUID(9, 9)))
        assertNull(table.get(UUID(9, 9)))
    }

    @Test
    fun `a token cannot be saved twice`() {
        val table = table()
        assertTrue(table.put(entry(1)))
        assertFalse(table.put(entry(1)))
    }

    @Test
    fun `an animal leaves the table once, also after a restart`() {
        val first = table()
        first.put(entry(1))
        database?.close()
        val second = table()
        assertEquals(UUID(1, 1), second.take(UUID(1, 1))?.token)
        assertNull(second.take(UUID(1, 1)))
        assertNull(second.get(UUID(1, 1)))
    }

    @Test
    fun `two copies let out at once give one animal`() {
        val table = table()
        table.put(entry(1))
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val winners = AtomicInteger()
        val done = CountDownLatch(8)
        repeat(8) {
            pool.execute {
                start.await()
                if (table.take(UUID(1, 1)) != null) winners.incrementAndGet()
                done.countDown()
            }
        }
        start.countDown()
        assertTrue(done.await(20, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals(1, winners.get())
    }

    @Test
    fun `an unreadable row is skipped`() {
        val table = table()
        val token = UUID(1, 7)
        checkNotNull(database).write {
            val columns = "token, owner, species, data, tick"
            exec("INSERT INTO stored_animals ($columns) VALUES ('x', '$owner', 'horse', X'00', 1)")
            exec("INSERT INTO stored_animals ($columns) VALUES ('$token', 'x', 'horse', X'0102', 1)")
        }
        assertEquals(emptyList<StoredAnimal>(), table.of(owner))
        assertNull(table.take(token))
        checkNotNull(database).read {
            exec("SELECT data FROM stored_animals WHERE token = '$token'") {
                assertTrue(it.next())
                assertArrayEquals(byteArrayOf(1, 2), it.getBytes(1))
            }
        }
    }
}
