package dev.roxandi.manimals.core.db

import java.sql.Connection
import java.sql.SQLException
import javax.sql.DataSource

private const val APPLIED_AT_PARAMETER = 3

/** One version of the schema: its number, a name for the log and the SQL resource `V<n>__<name>.sql`. */
public data class Migration(
    public val version: Int,
    public val name: String,
    public val resource: String,
)

/** The schema steps of the plugin, applied in version order on open (P3-03). */
public object Migrator {
    private val companions = Migration(5, "companions", "db/V5__companions.sql")

    public val ALL: List<Migration> =
        listOf(
            Migration(1, "init", "db/V1__init.sql"),
            Migration(2, "owners_position", "db/V2__owners_position.sql"),
            Migration(3, "stored_animals", "db/V3__stored_animals.sql"),
            Migration(4, "pending_release", "db/V4__pending_release.sql"),
            companions,
            Migration(6, "character_identity", "db/V6__character_identity.sql"),
        )

    /**
     * Applies every migration of [migrations] that the database does not have yet, each in its own transaction, and
     * records it in `schema_version` with [appliedAt]. A step that fails rolls back and throws [SQLException].
     */
    public fun migrate(
        source: DataSource,
        migrations: List<Migration> = ALL,
        appliedAt: Long = 0,
        log: (String) -> Unit = {},
    ) {
        source.connection.use { connection ->
            ensureVersionTable(connection)
            val applied = appliedVersions(connection)
            for (migration in migrations.sortedBy { it.version }) {
                if (migration.version in applied) continue
                apply(connection, migration, appliedAt)
                log("MAnimals: database migration V${migration.version} (${migration.name}) applied")
            }
        }
    }

    private fun ensureVersionTable(connection: Connection) {
        connection.createStatement().use { statement ->
            statement.executeUpdate(
                """
                CREATE TABLE IF NOT EXISTS schema_version (
                    version INT NOT NULL PRIMARY KEY,
                    name VARCHAR(128) NOT NULL,
                    applied_at BIGINT NOT NULL
                )
                """.trimIndent(),
            )
        }
    }

    private fun appliedVersions(connection: Connection): Set<Int> {
        val versions = HashSet<Int>()
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT version FROM schema_version").use { rows ->
                while (rows.next()) versions += rows.getInt(1)
            }
        }
        return versions
    }

    private fun apply(
        connection: Connection,
        migration: Migration,
        appliedAt: Long,
    ) {
        val script =
            checkNotNull(javaClass.classLoader.getResourceAsStream(migration.resource)) {
                "missing SQL migration ${migration.resource}"
            }.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val autoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            connection.createStatement().use { statement ->
                val dialect = connection.metaData.databaseProductName
                val maria = dialect == "MariaDB"
                for (sql in statements(script)) {
                    val ddl =
                        when {
                            dialect == "PostgreSQL" && "data BLOB" in sql -> sql.replace("data BLOB", "data BYTEA")

                            maria && migration == companions -> sql.replace("data BLOB", "data LONGBLOB")

                            // MariaDB implicitly commits each ALTER, even if a later statement fails.
                            maria || dialect == "PostgreSQL" -> sql.replace("ADD COLUMN ", "ADD COLUMN IF NOT EXISTS ")

                            else -> sql
                        }
                    statement.executeUpdate(ddl)
                }
            }
            connection
                .prepareStatement("INSERT INTO schema_version (version, name, applied_at) VALUES (?, ?, ?)")
                .use { insert ->
                    insert.setInt(1, migration.version)
                    insert.setString(2, migration.name)
                    insert.setLong(APPLIED_AT_PARAMETER, appliedAt)
                    insert.executeUpdate()
                }
            connection.commit()
        } catch (e: SQLException) {
            connection.rollback()
            throw e
        } finally {
            connection.autoCommit = autoCommit
        }
    }

    /**
     * Splits [script] into statements at `;`, dropping `--` comment lines. The migrations of the plugin have no
     * strings with a semicolon or a body with its own separators.
     */
    public fun statements(script: String): List<String> =
        script
            .lineSequence()
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")
            .split(';')
            .map(String::trim)
            .filter(String::isNotEmpty)
}
