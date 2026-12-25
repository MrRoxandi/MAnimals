package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode
import java.nio.file.Path

private const val MIN_PORT = 1
private const val POSTGRESQL_PORT = 5432
private const val MARIADB_PORT = 3306
private const val MAX_PORT = 65_535
private const val MIN_POOL = 1
private const val MAX_POOL = 64

/** The database engines MAnimals can store into; SQLite needs no server (ARCHITECTURE 5). */
public enum class DatabaseType {
    SQLITE,
    MARIADB,
    POSTGRESQL,
}

/** The `db` section of `config.yml`: SQLite by default, MariaDB when `type: mariadb`. */
public data class DatabaseSettings(
    public val type: DatabaseType = DatabaseType.SQLITE,
    /** The SQLite file, relative to the plugin folder unless absolute. */
    public val file: String = "manimals.db",
    public val host: String = "localhost",
    public val port: Int = if (type == DatabaseType.POSTGRESQL) POSTGRESQL_PORT else MARIADB_PORT,
    public val name: String = "manimals",
    public val user: String = "manimals",
    public val password: String = "",
    /** Connections of the MariaDB pool; SQLite always uses one, so its writers never clash. */
    public val pool: Int = 4,
) {
    /** The JDBC URL of the database; [folder] holds a relative SQLite file. */
    public fun url(folder: Path): String =
        when (type) {
            DatabaseType.SQLITE -> "jdbc:sqlite:${sqlitePath(folder)}"
            DatabaseType.MARIADB -> "jdbc:mariadb://$host:$port/$name"
            DatabaseType.POSTGRESQL -> "jdbc:postgresql://$host:$port/$name"
        }

    public val maxPool: Int get() = if (type == DatabaseType.SQLITE) 1 else pool

    private fun sqlitePath(folder: Path): String {
        if (file == ":memory:") return file
        return folder
            .resolve(file)
            .toAbsolutePath()
            .normalize()
            .toString()
    }
}

/** Reads the `db` section of `config.yml`; a wrong value keeps its default and is reported. */
public fun dbSettings(
    settings: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): DatabaseSettings {
    val section = settings?.get("db") ?: return DatabaseSettings()
    if (section !is MapNode) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "db must be a mapping", section.pos)
        return DatabaseSettings()
    }
    val defaults = DatabaseSettings(type = databaseType(section["type"], diagnostics))
    return DatabaseSettings(
        type = defaults.type,
        file = section.text("file", defaults.file, diagnostics),
        host = section.text("host", defaults.host, diagnostics),
        port = section.whole("port", defaults.port, MIN_PORT..MAX_PORT, diagnostics),
        name = section.text("name", defaults.name, diagnostics),
        user = section.text("user", defaults.user, diagnostics),
        password = password(section["password"], diagnostics),
        pool = section.whole("pool", defaults.pool, MIN_POOL..MAX_POOL, diagnostics),
    )
}

private fun databaseType(
    node: dev.roxandi.quill.core.RawNode?,
    diagnostics: MutableList<Diagnostic>,
): DatabaseType {
    if (node == null) return DatabaseType.SQLITE
    val type = DatabaseType.entries.find { it.name.equals((node as? ScalarNode)?.value, ignoreCase = true) }
    if (type == null) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "db.type is sqlite, mariadb or postgresql", node.pos)
    }
    return type ?: DatabaseType.SQLITE
}

private fun password(
    node: dev.roxandi.quill.core.RawNode?,
    diagnostics: MutableList<Diagnostic>,
): String =
    when (node) {
        null -> {
            ""
        }

        is ScalarNode -> {
            node.value
        }

        else -> {
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "db.password is a text", node.pos)
            ""
        }
    }

private fun MapNode.text(
    key: String,
    default: String,
    diagnostics: MutableList<Diagnostic>,
): String {
    val node = this[key] ?: return default
    val value = (node as? ScalarNode)?.value?.takeIf { it.isNotBlank() }
    if (value == null) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "db.$key is a text", node.pos)
    }
    return value ?: default
}

private fun MapNode.whole(
    key: String,
    default: Int,
    range: IntRange,
    diagnostics: MutableList<Diagnostic>,
): Int {
    val node = this[key] ?: return default
    val value = (node as? ScalarNode)?.value?.toIntOrNull()?.takeIf { it in range }
    if (value == null) {
        diagnostics +=
            Diagnostic(
                DiagnosticCode.WRONG_VALUE,
                "db.$key is a whole number from ${range.first} to ${range.last}",
                node.pos,
            )
    }
    return value ?: default
}
