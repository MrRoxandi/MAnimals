package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.JournalEntry
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Parents
import dev.roxandi.manimals.api.Pedigree
import dev.roxandi.manimals.core.pedigree.Inbreeding
import java.sql.Connection
import java.sql.PreparedStatement
import java.util.UUID

// The columns of `life_journal.detail`; a longer note is cut.
private const val MAX_DETAIL = 512

/**
 * The pedigree and life journal stored in the tables of `V1__init.sql`. Reads run after the queued writes, so a
 * record made just before is seen; writes are queued to [Database.writer] and never block the caller.
 */
public class SqlPedigree(
    private val database: Database,
) : Pedigree {
    override fun parents(id: UUID): Parents? = database.read { connection -> fetch(connection, listOf(id))[id] }

    override fun ancestors(
        id: UUID,
        generations: Int,
    ): Map<UUID, Parents> = loadTree(listOf(id), generations).minus(id)

    override fun inbreeding(
        sire: UUID?,
        dam: UUID?,
        generations: Int,
    ): Double {
        val depth = generations.coerceIn(0, Pedigree.MAX_GENERATIONS)
        if (sire == null || dam == null || depth == 0) return 0.0
        // The child is generation 0; its parents are generation 1, so `depth - 1` more levels are loaded below them.
        val tree = loadTree(listOf(sire, dam), depth - 1)
        return Inbreeding.coefficient(sire, dam, tree)
    }

    override fun birth(
        child: UUID,
        sire: UUID?,
        dam: UUID?,
        species: NamespacedId,
        breed: String?,
        tick: Long,
        detail: String,
    ) {
        val note = detail.ifBlank { "born ${species.value}${breed?.let { " $it" }.orEmpty()}" }
        database.write { connection ->
            connection.prepareStatement("DELETE FROM pedigree WHERE child = ?").use { statement ->
                statement.bind(child.toString())
                statement.executeUpdate()
            }
            connection
                .prepareStatement(
                    "INSERT INTO pedigree (child, sire, dam, species, breed, born_tick) VALUES (?, ?, ?, ?, ?, ?)",
                ).use { insert ->
                    insert.bind(child.toString(), sire?.toString(), dam?.toString(), species.value, breed, tick)
                    insert.executeUpdate()
                }
            insertJournal(connection, child, tick, JournalKind.BIRTH, note)
            sire?.let { insertJournal(connection, it, tick, JournalKind.OFFSPRING, "child $child") }
            dam?.let { insertJournal(connection, it, tick, JournalKind.OFFSPRING, "child $child") }
        }
    }

    override fun note(
        animal: UUID,
        tick: Long,
        kind: JournalKind,
        detail: String,
    ) {
        database.write { connection -> insertJournal(connection, animal, tick, kind, detail) }
    }

    override fun journal(
        animal: UUID,
        limit: Int,
    ): List<JournalEntry> {
        if (limit <= 0) return emptyList()
        val entries =
            database.read { connection ->
                val sql =
                    "SELECT tick, kind, detail FROM life_journal WHERE animal = ? " +
                        "ORDER BY tick DESC, seq DESC LIMIT ?"
                connection.prepareStatement(sql).use { select ->
                    select.bind(animal.toString(), limit)
                    val rows = ArrayList<JournalEntry>()
                    select.executeQuery().use { result ->
                        while (result.next()) {
                            rows +=
                                JournalEntry(
                                    tick = result.getLong("tick"),
                                    kind = kindOf(result.getString("kind")),
                                    detail = result.getString("detail"),
                                )
                        }
                    }
                    rows
                }
            }
        return entries.asReversed()
    }

    // The tree around [roots]: each key is an animal and its value the parents that are still inside the generations.
    // Roots are at level 0; a root is in the result only when [generations] allows at least one more level below it,
    // so `loadTree(listOf(id), generations).minus(id)` is the ancestors of `id`.
    private fun loadTree(
        roots: List<UUID>,
        generations: Int,
    ): Map<UUID, Parents> {
        val depth = generations.coerceIn(0, Pedigree.MAX_GENERATIONS)
        if (depth == 0 || roots.isEmpty()) return emptyMap()
        val result = LinkedHashMap<UUID, Parents>()
        val expanded = HashSet<UUID>()
        var frontier = roots.distinct()
        for (level in 0..depth) {
            val rows = database.read { connection -> fetch(connection, frontier) }
            val next = ArrayList<UUID>()
            for (animal in frontier) {
                if (!expanded.add(animal)) continue
                val parents = rows[animal]
                if (level == depth || parents == null) {
                    result[animal] = Parents(null, null)
                } else {
                    result[animal] = parents
                    parents.sire?.let(next::add)
                    parents.dam?.let(next::add)
                }
            }
            if (level == depth || next.isEmpty()) break
            frontier = next
        }
        return result
    }

    private fun fetch(
        connection: Connection,
        ids: List<UUID>,
    ): Map<UUID, Parents> {
        if (ids.isEmpty()) return emptyMap()
        val placeholders = ids.joinToString(", ") { "?" }
        val result = HashMap<UUID, Parents>()
        connection
            .prepareStatement("SELECT child, sire, dam FROM pedigree WHERE child IN ($placeholders)")
            .use { select ->
                select.bind(*ids.map { it.toString() }.toTypedArray())
                select.executeQuery().use { rows ->
                    while (rows.next()) {
                        val child = uuid(rows.getString("child")) ?: continue
                        result[child] = Parents(uuid(rows.getString("sire")), uuid(rows.getString("dam")))
                    }
                }
            }
        return result
    }

    private fun insertJournal(
        connection: Connection,
        animal: UUID,
        tick: Long,
        kind: JournalKind,
        detail: String,
    ) {
        val key = animal.toString()
        val name = kind.name
        val next =
            connection
                .prepareStatement("SELECT COALESCE(MAX(seq), -1) + 1 FROM life_journal WHERE animal = ?")
                .use { select ->
                    select.bind(key)
                    select.executeQuery().use { rows -> if (rows.next()) rows.getInt(1) else 0 }
                }
        connection
            .prepareStatement(
                "INSERT INTO life_journal (animal, seq, tick, kind, detail) VALUES (?, ?, ?, ?, ?)",
            ).use { insert ->
                insert.bind(key, next, tick, name, detail.take(MAX_DETAIL))
                insert.executeUpdate()
            }
    }

    private fun uuid(text: String?): UUID? = text?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun kindOf(name: String): JournalKind =
        runCatching { JournalKind.valueOf(name) }.getOrDefault(JournalKind.NOTE)
}

// Binds positional parameters in order without an index literal for every column.
internal fun PreparedStatement.bind(vararg values: Any?) {
    values.forEachIndexed { index, value ->
        when (value) {
            null -> setObject(index + 1, null)
            is String -> setString(index + 1, value)
            is Int -> setInt(index + 1, value)
            is Long -> setLong(index + 1, value)
            else -> error("unsupported parameter ${value::class.simpleName}")
        }
    }
}
