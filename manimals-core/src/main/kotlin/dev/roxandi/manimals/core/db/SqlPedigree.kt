package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.JournalEntry
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Parents
import dev.roxandi.manimals.api.Pedigree
import dev.roxandi.manimals.core.pedigree.Inbreeding
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.max
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.upsert
import java.util.UUID

// The columns of `life_journal.detail`; a longer note is cut.
private const val MAX_DETAIL = 512

private object Lineage : Table("pedigree") {
    val child = varchar("child", 36)
    val sire = varchar("sire", 36).nullable()
    val dam = varchar("dam", 36).nullable()
    val species = varchar("species", 128)
    val breed = varchar("breed", 128).nullable()
    val bornTick = long("born_tick")
    override val primaryKey = PrimaryKey(child)
}

private object Journal : Table("life_journal") {
    val animal = varchar("animal", 36)
    val seq = integer("seq")
    val tick = long("tick")
    val kind = varchar("kind", 32)
    val detail = varchar("detail", MAX_DETAIL)
    override val primaryKey = PrimaryKey(animal, seq)
}

/**
 * The pedigree and life journal stored in the tables of `V1__init.sql`. Reads run after the queued writes, so a
 * record made just before is seen; writes are queued to [Database.writer] and never block the caller.
 */
public class SqlPedigree(
    private val database: Database,
) : Pedigree {
    override fun parents(id: UUID): Parents? = database.read { fetch(listOf(id))[id] }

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
        database.write {
            Lineage.upsert {
                it[Lineage.child] = child.toString()
                it[Lineage.sire] = sire?.toString()
                it[Lineage.dam] = dam?.toString()
                it[Lineage.species] = species.value
                it[Lineage.breed] = breed
                it[bornTick] = tick
            }
            insertJournal(child, tick, JournalKind.BIRTH, note)
            sire?.let { insertJournal(it, tick, JournalKind.OFFSPRING, "child $child") }
            dam?.let { insertJournal(it, tick, JournalKind.OFFSPRING, "child $child") }
        }
        database.onAnimalRecord(child)
        sire?.let(database.onAnimalRecord)
        dam?.let(database.onAnimalRecord)
    }

    override fun note(
        animal: UUID,
        tick: Long,
        kind: JournalKind,
        detail: String,
    ) {
        database.write { insertJournal(animal, tick, kind, detail) }
        database.onAnimalRecord(animal)
    }

    override fun journal(
        animal: UUID,
        limit: Int,
    ): List<JournalEntry> {
        if (limit <= 0) return emptyList()
        val entries =
            database.read {
                Journal
                    .select(Journal.tick, Journal.kind, Journal.detail)
                    .where { Journal.animal eq animal.toString() }
                    .orderBy(Journal.tick to SortOrder.DESC, Journal.seq to SortOrder.DESC)
                    .limit(limit)
                    .map { JournalEntry(it[Journal.tick], kindOf(it[Journal.kind]), it[Journal.detail]) }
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
            val rows = database.read { fetch(frontier) }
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

    private fun fetch(ids: List<UUID>): Map<UUID, Parents> =
        Lineage
            .select(Lineage.child, Lineage.sire, Lineage.dam)
            .where { Lineage.child inList ids.map(UUID::toString) }
            .mapNotNull { row ->
                uuid(row[Lineage.child])?.let {
                    it to
                        Parents(uuid(row[Lineage.sire]), uuid(row[Lineage.dam]))
                }
            }.toMap()

    private fun insertJournal(
        animal: UUID,
        tick: Long,
        kind: JournalKind,
        detail: String,
    ) {
        val key = animal.toString()
        val maxSeq = Journal.seq.max()
        val last = Journal.select(maxSeq).where { Journal.animal eq key }.single()[maxSeq]
        Journal.insert {
            it[Journal.animal] = key
            it[seq] = (last ?: -1) + 1
            it[Journal.tick] = tick
            it[Journal.kind] = kind.name
            it[Journal.detail] = detail.take(MAX_DETAIL)
        }
    }

    private fun uuid(text: String?): UUID? = text?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private fun kindOf(name: String): JournalKind =
        runCatching { JournalKind.valueOf(name) }.getOrDefault(JournalKind.NOTE)
}
