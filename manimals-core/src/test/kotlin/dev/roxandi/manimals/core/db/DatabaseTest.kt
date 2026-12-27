package dev.roxandi.manimals.core.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.time.Phase
import dev.roxandi.manimals.core.time.RuntimeTimings
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.quill.core.MapNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

@Tag("R-GEN-03")
class DatabaseTest {
    @TempDir
    lateinit var folder: Path

    private fun settings(yaml: String): DatabaseSettings {
        val root = YamlLoader.load("config.yml", yaml).root as MapNode
        return dbSettings(root, mutableListOf())
    }

    private fun open(settings: DatabaseSettings = DatabaseSettings()): Database =
        checkNotNull(Database.open(settings, folder)) { "database did not open" }

    private fun dataSource(file: String): HikariDataSource =
        HikariDataSource(HikariConfig().apply { jdbcUrl = "jdbc:sqlite:${folder.resolve(file).toAbsolutePath()}" })

    @Test
    fun `malformed database selectors are reported`() {
        for (yaml in listOf("db: postgres", "db: {type: [postgresql]}")) {
            val root = YamlLoader.load("config.yml", yaml).root as MapNode
            val diagnostics = mutableListOf<dev.roxandi.manimals.engine.config.Diagnostic>()
            dbSettings(root, diagnostics)
            assertEquals(1, diagnostics.size, yaml)
        }
    }

    @Test
    fun `migrations create the schema on an empty database`() {
        val data = dataSource("empty.db")
        Migrator.migrate(data)
        data.connection.use { connection ->
            val tables = HashSet<String>()
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'").use { rows ->
                    while (rows.next()) tables += rows.getString(1)
                }
            }
            assertTrue(
                tables.containsAll(setOf("schema_version", "pedigree", "owners_index", "life_journal")),
                tables.toString(),
            )
        }
        data.close()
    }

    @Test
    fun `a later migration applies over the previous one and keeps its rows`() {
        val data = dataSource("upgrade.db")
        Migrator.migrate(data, Migrator.ALL, appliedAt = 10)
        data.connection.use { connection ->
            connection.createStatement().use {
                it.executeUpdate("INSERT INTO owners_index (animal, owner, since_tick) VALUES ('a', 'o', 1)")
            }
        }
        val second = Migration(7, "test", "db/test/V2__test.sql")
        Migrator.migrate(data, Migrator.ALL + second, appliedAt = 20)
        // Running it again does nothing.
        Migrator.migrate(data, Migrator.ALL + second, appliedAt = 30)
        data.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT COUNT(*) FROM owners_index").use { rows ->
                    rows.next()
                    assertEquals(1, rows.getInt(1))
                }
                statement.executeQuery("SELECT COUNT(*) FROM test_table").use { rows ->
                    rows.next()
                    assertEquals(0, rows.getInt(1))
                }
                statement.executeQuery("SELECT version, applied_at FROM schema_version ORDER BY version").use { rows ->
                    val applied = ArrayList<Pair<Int, Long>>()
                    while (rows.next()) applied += rows.getInt(1) to rows.getLong(2)
                    assertEquals((1..6).map { it to 10L } + (7 to 20L), applied)
                }
            }
        }
        data.close()
    }

    @Test
    fun `a broken migration rolls back and reports the failure`() {
        val data = dataSource("broken.db")
        val broken = Migration(7, "broken", "db/test/V2__none.sql")
        val error = runCatching { Migrator.migrate(data, Migrator.ALL + broken) }.exceptionOrNull()
        assertNotNull(error)
        data.close()
    }

    @Test
    fun `an unreachable database turns off instead of throwing`() {
        val logs = mutableListOf<String>()
        val database =
            Database.open(
                DatabaseSettings(type = DatabaseType.MARIADB, host = "127.0.0.1", port = 1, name = "none", user = "u"),
                folder,
                log = { logs += it },
            )
        assertNull(database)
        assertTrue(logs.single().startsWith("MAnimals: the database is off"), logs.toString())
    }

    @Test
    fun `db settings read the file or the server and report wrong values`() {
        val defaults = settings("other: true")
        assertEquals(DatabaseSettings(), defaults)
        val mariadb =
            settings(
                """
                db:
                  type: mariadb
                  host: 10.0.0.5
                  port: 3307
                  name: farm
                  user: root
                  password: ''
                  pool: 8
                """.trimIndent(),
            )
        assertEquals(DatabaseType.MARIADB, mariadb.type)
        assertEquals("jdbc:mariadb://10.0.0.5:3307/farm", mariadb.url(folder))
        assertEquals(8, mariadb.maxPool)
        assertEquals("", mariadb.password)
        val postgres = settings("db: { type: postgresql, host: pg, name: farm }")
        assertEquals("jdbc:postgresql://pg:5432/farm", postgres.url(folder))
        val sqlite = settings("db: { file: data/farm.sqlite, pool: 9 }")
        assertEquals(DatabaseType.SQLITE, sqlite.type)
        assertEquals(1, sqlite.maxPool)
        assertTrue(sqlite.url(folder).contains("farm.sqlite"))

        val diagnostics = mutableListOf<dev.roxandi.manimals.engine.config.Diagnostic>()
        val root = YamlLoader.load("config.yml", "db: { type: postgres, port: 0, pool: 0, file: '' }").root as MapNode
        val wrong = dbSettings(root, diagnostics)
        assertEquals(DatabaseSettings(), wrong)
        assertEquals(4, diagnostics.size)
    }

    @Test
    fun `a rejected read on a closed writer leaves no phantom queue entry`() {
        val timings = RuntimeTimings().apply { enabled = true }
        val writer = DbWriter()
        writer.timings = timings
        writer.close()

        assertThrows(RejectedExecutionException::class.java) { writer.call { error("closed writer ran the read") } }
        assertEquals(0L, timings.waiting)
        assertEquals(0L, timings.calls(Phase.DB_WAIT))
        assertEquals(0L, timings.calls(Phase.DB_WORK))
    }

    @Test
    fun `the writer runs writes in order and keeps everything queued before close`() {
        val writer = DbWriter()
        val order = java.util.concurrent.CopyOnWriteArrayList<Int>()
        repeat(200) { writer.submit { order += it } }
        writer.close()
        assertEquals((0 until 200).toList(), order.toList())
        // Writes after close are ignored, and closing twice is safe.
        writer.submit { order += 999 }
        writer.close()
        assertEquals(200, order.size)
    }

    @Test
    fun `every queued pedigree write survives shutdown`() {
        val child = UUID.randomUUID()
        val database = open()
        val pedigree = SqlPedigree(database)
        val sire = UUID.randomUUID()
        val dam = UUID.randomUUID()
        pedigree.birth(child, sire, dam, NamespacedId.of("horse"), "arab", tick = 7)
        repeat(95) { pedigree.note(child, tick = 10L + it, JournalKind.NOTE, "n$it") }
        // No read happens here: the records are only in the queue when the plugin stops.
        database.close()

        val reopened = open()
        val again = SqlPedigree(reopened)
        assertEquals(sire to dam, again.parents(child)?.let { it.sire to it.dam })
        assertEquals(96, again.journal(child, limit = 500).size)
        assertEquals(JournalKind.BIRTH, again.journal(child, limit = 500).first().kind)
        reopened.close()
    }

    @Test
    fun `the pedigree stores parents, ancestors within the depth and the journal`() {
        val database = open()
        val pedigree = SqlPedigree(database)
        val (p1, p2, s, d) = listOf(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID())
        val child = UUID.randomUUID()
        val grand = UUID.randomUUID()
        pedigree.birth(s, p1, p2, NamespacedId.of("horse"), null, tick = 1)
        pedigree.birth(d, p1, p2, NamespacedId.of("horse"), null, tick = 2)
        pedigree.birth(child, s, d, NamespacedId.of("horse"), null, tick = 3)
        pedigree.birth(grand, child, UUID.randomUUID(), NamespacedId.of("horse"), null, tick = 4)
        pedigree.note(child, tick = 5, JournalKind.DISEASE, "flu")
        pedigree.note(child, tick = 5, JournalKind.CURE, "healed")
        pedigree.note(child, tick = 5, JournalKind.CURE, "again")

        assertNull(pedigree.parents(p1))
        assertNull(pedigree.parents(UUID.randomUUID()))
        assertEquals(0.25, pedigree.inbreeding(s, d, generations = 5), 1e-12)
        assertEquals(0.25, pedigree.inbreeding(s, d, generations = 2), 1e-12)
        // One generation keeps only the parents themselves, so the shared grandparents are out of reach.
        assertEquals(0.0, pedigree.inbreeding(s, d, generations = 1), 1e-12)
        assertEquals(0.0, pedigree.inbreeding(s, null, generations = 5), 0.0)
        assertEquals(0.0, pedigree.inbreeding(s, d, generations = 0), 0.0)

        val two = pedigree.ancestors(child, generations = 2)
        assertEquals(setOf(s, d, p1, p2), two.keys)
        assertEquals(setOf(s, d), pedigree.ancestors(child, generations = 1).keys)

        val journal = pedigree.journal(child, limit = 50)
        assertEquals(
            listOf(JournalKind.BIRTH, JournalKind.OFFSPRING, JournalKind.DISEASE, JournalKind.CURE, JournalKind.CURE),
            journal.map { it.kind },
        )
        assertEquals("born manimals:horse", journal.first().detail)
        assertEquals(listOf("healed", "again"), journal.takeLast(2).map { it.detail })
        assertEquals(2, pedigree.journal(child, limit = 2).size)
        assertTrue(pedigree.journal(child, limit = 0).isEmpty())
        // The parents got an offspring note too, after their own birth.
        assertEquals(JournalKind.OFFSPRING, pedigree.journal(s).last().kind)
        assertEquals(listOf(JournalKind.BIRTH, JournalKind.OFFSPRING), pedigree.journal(s).map { it.kind })
        assertEquals("child $child", pedigree.journal(d).last().detail)
        database.close()
    }

    @Test
    fun `an unknown kind in the journal reads as a note and a long detail is cut`() {
        val database = open()
        val id = UUID.randomUUID()
        database.write {
            exec(
                "INSERT INTO life_journal (animal, seq, tick, kind, detail) VALUES ('$id', 0, 1, 'SOMETHING_NEW', 'x')",
            )
        }
        val pedigree = SqlPedigree(database)
        assertEquals(listOf(JournalKind.NOTE), pedigree.journal(id).map { it.kind })
        pedigree.note(id, 2, JournalKind.NOTE, "y".repeat(2_000))
        assertEquals(
            512,
            pedigree
                .journal(id)
                .last()
                .detail.length,
        )
        database.close()
    }

    @Test
    fun `reads and writes from another thread work and a read waits for queued writes`() {
        val database = open()
        val pedigree = SqlPedigree(database)
        val id = UUID.randomUUID()
        val latch = CountDownLatch(1)
        val thread =
            Thread {
                repeat(50) { pedigree.note(id, tick = it.toLong(), JournalKind.NOTE, "t$it") }
                latch.countDown()
            }
        thread.start()
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        thread.join()
        assertEquals(50, pedigree.journal(id, limit = 100).size)
        database.close()
    }
}
