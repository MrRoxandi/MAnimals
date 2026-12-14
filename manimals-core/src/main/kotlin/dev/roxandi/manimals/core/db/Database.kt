package dev.roxandi.manimals.core.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection

/**
 * The open database of the plugin: a HikariCP pool, the single [writer] thread and the applied migrations.
 * [read] runs on the calling thread when the pool allows it (SQLite has one connection, so it shares the writer's
 * thread); [write] is only ever queued to [writer], so every write comes from one thread in order (ARCHITECTURE 5).
 */
public class Database private constructor(
    private val source: HikariDataSource,
    public val writer: DbWriter,
) : AutoCloseable {
    /** Runs [block] with a connection after every write queued before the call. */
    public fun <T> read(block: (Connection) -> T): T = writer.call { source.connection.use(block) }

    /** Queues [block] to the writer; the caller is not blocked. */
    public fun write(block: (Connection) -> Unit) {
        writer.submit { source.connection.use(block) }
    }

    override fun close() {
        writer.close()
        source.close()
    }

    public companion object {
        /**
         * Opens the database of [settings] under [folder], applies the migrations and returns it; when the database
         * cannot be opened or migrated the error goes to [log] and null is returned, so the rest of the plugin runs.
         */
        @Suppress("TooGenericExceptionCaught")
        public fun open(
            settings: DatabaseSettings,
            folder: Path,
            appliedAt: Long = 0,
            log: (String) -> Unit = {},
            migrations: List<Migration> = Migrator.ALL,
        ): Database? {
            var source: HikariDataSource? = null
            return try {
                if (settings.type == DatabaseType.SQLITE && settings.file != ":memory:") {
                    folder.resolve(settings.file).parent?.let(Files::createDirectories)
                }
                val config =
                    HikariConfig().apply {
                        poolName = "manimals-db"
                        jdbcUrl = settings.url(folder)
                        maximumPoolSize = settings.maxPool
                        if (settings.type == DatabaseType.MARIADB) {
                            username = settings.user
                            password = settings.password
                        }
                        // SQLite refuses a read and a write at once; the writer thread serializes them anyway.
                        isAutoCommit = true
                    }
                source = HikariDataSource(config)
                Migrator.migrate(source, migrations, appliedAt, log)
                Database(source, DbWriter())
            } catch (e: Exception) {
                log("MAnimals: the database is off: ${e.message}")
                source?.closeQuietly()
                null
            }
        }
    }
}

private fun HikariDataSource.closeQuietly() {
    runCatching { close() }
}
