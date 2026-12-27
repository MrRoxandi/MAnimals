package dev.roxandi.manimals.core.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import org.jetbrains.exposed.v1.jdbc.Database as ExposedDatabase

/**
 * The open database of the plugin: a HikariCP pool, the single [writer] thread and the applied migrations.
 * [read] waits for the writer; [write] is queued without waiting.
 */
public class Database private constructor(
    private val source: HikariDataSource,
    public val writer: DbWriter,
    internal val ownerRecovery: OwnerRecovery,
    internal val deathRecovery: DeathRecovery,
) : AutoCloseable {
    private val exposed = ExposedDatabase.connect(source)

    // Invalidate retirement checks that may have read before this owner or journal write was queued.
    internal var onAnimalRecord: (UUID) -> Unit = {}

    // Only admission counts and the retirement CAS share this lock. SQL, submissions and callbacks run outside it.
    private val admitting = mutableMapOf<UUID, Int>()

    internal fun record(
        vararg animals: UUID?,
        submit: () -> Unit,
    ) {
        synchronized(admitting) {
            for (id in animals) if (id != null) admitting[id] = (admitting[id] ?: 0) + 1
        }
        try {
            submit()
            for (id in animals) if (id != null) onAnimalRecord(id)
        } finally {
            synchronized(admitting) {
                for (id in animals) if (id != null) admitting.computeIfPresent(id) { _, n -> (n - 1).takeIf { it > 0 } }
            }
        }
    }

    internal fun claimRetirement(
        animal: UUID,
        claim: () -> Boolean,
    ): Boolean = synchronized(admitting) { animal !in admitting && claim() }

    /** For writer tasks that must observe transaction commit or failure. */
    internal fun <T> onWriter(block: JdbcTransaction.() -> T): T = transaction(exposed, statement = block)

    /** Runs [block] after every write queued before the call. */
    public fun <T> read(block: JdbcTransaction.() -> T): T = writer.call { onWriter(block) }

    /** Queues [block] to the writer; the caller is not blocked. */
    public fun write(block: JdbcTransaction.() -> Unit) {
        writer.submit { onWriter(block) }
    }

    override fun close() {
        writer.close()
        TransactionManager.closeAndUnregister(exposed)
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
                        if (settings.type != DatabaseType.SQLITE) {
                            username = settings.user
                            password = settings.password
                        }
                        // SQLite refuses a read and a write at once; the writer thread serializes them anyway.
                        isAutoCommit = true
                    }
                source = HikariDataSource(config)
                Migrator.migrate(source, migrations, appliedAt, log)
                val target = UUID.nameUUIDFromBytes(config.jdbcUrl.toByteArray())
                Database(
                    source,
                    DbWriter(),
                    OwnerRecovery(folder.resolve("owner-index-pending"), target),
                    DeathRecovery(folder.resolve("companion-deaths-pending"), target),
                )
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
