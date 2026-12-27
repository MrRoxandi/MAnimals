package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerIndex
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.upsert
import java.util.UUID

private const val MAX_NAME = 64

private object Owners : Table("owners_index") {
    val animal = varchar("animal", 36)
    val owner = varchar("owner", 36)
    val sinceTick = long("since_tick")
    val species = varchar("species", 128)
    val name = varchar("name", MAX_NAME).nullable()
    val world = varchar("world", 36).nullable()
    val x = double("x")
    val y = double("y")
    val z = double("z")
    override val primaryKey = PrimaryKey(animal)
}

/** The owners index in the table `owners_index`; writes are queued to [Database.writer] (R-OWN-05). */
@Suppress("TooManyFunctions")
public class SqlOwnerIndex(
    private val database: Database,
    private val log: (String) -> Unit = {},
) : OwnerIndex {
    private val recovery = database.ownerRecovery
    private val companions = SqlCompanions(database)
    private val failed = java.util.concurrent.ConcurrentHashMap<UUID, OwnerChange>()

    @Volatile
    private var recoveryFault: Throwable? = null

    @Volatile
    private var unavailable = true

    init {
        database.writer.submit {
            runCatching { failed.putAll(recovery.load()) }
                .onSuccess { unavailable = failed.isNotEmpty() }
                .onFailure(::disable)
        }
    }

    override fun available(): Boolean = !unavailable && !database.writer.closed

    // A normal read replays the journal. Diagnostics must never initiate that work.
    internal fun evidence(id: UUID? = null): String {
        val state =
            when {
                recoveryFault != null -> "RECOVERY_FAILED"
                id != null && failed.containsKey(id) -> "STALE"
                !available() -> "UNAVAILABLE"
                else -> "AVAILABLE"
            }
        return "$state pending=${failed.size}"
    }

    private fun disable(failure: Throwable) {
        unavailable = true
        recoveryFault = failure
        log("MAnimals: owner index disabled; check owner-index-pending before restarting: $failure")
    }

    private fun queue(change: OwnerChange) {
        database.record(change.id) {
            database.writer.submit {
                if (recoveryFault != null) return@submit
                runCatching { commit(change.after(failed[change.id])) }.onFailure(::disable)
            }
        }
    }

    private fun commit(change: OwnerChange) {
        val id = change.id
        val replacing = failed.containsKey(id)
        // A crash between SQL commit and cleanup must only ever replay the newer change.
        if (replacing) recovery.save(change)
        runCatching {
            database.onWriter {
                applyChange(if (replacing) change.replay(companions) else change, verify = replacing)
            }
        }.onSuccess {
            if (replacing) clear(id)
        }.onFailure {
            unavailable = true
            if (!replacing) recovery.save(change)
            failed[id] = change
            log("MAnimals: owner index write failed for $id; will retry on read: ${it.message}")
        }
    }

    private fun clear(id: UUID) {
        recovery.clear(id)
        failed.remove(id)
    }

    private fun <T> read(query: JdbcTransaction.() -> T): T =
        database.writer.call {
            check(recoveryFault == null) { "Owner index recovery failed: $recoveryFault" }
            val result =
                database.onWriter {
                    failed.values.forEach { applyChange(it.replay(companions), verify = true) }
                    query()
                }
            if (failed.isNotEmpty()) {
                val ids = failed.keys.toList()
                ids.forEach(::clear)
                log("MAnimals: reconciled ${ids.size} owner index changes")
            }
            unavailable = false
            result
        }

    override fun put(entry: OwnedAnimal) = queue(entry.change(false))

    override fun position(entry: OwnedAnimal) = queue(entry.change(true))

    override fun remove(animal: UUID) {
        queue(OwnerChange(animal))
    }

    override fun of(owner: UUID): List<OwnedAnimal> =
        read {
            Owners
                .select(Owners.columns)
                .where { Owners.owner eq owner.toString() }
                .orderBy(Owners.sinceTick)
                .map { checkNotNull(entry(it)) { "Unreadable owner index row for $owner" } }
        }

    override fun get(animal: UUID): OwnedAnimal? =
        read {
            Owners
                .select(Owners.columns)
                .where { Owners.animal eq animal.toString() }
                .singleOrNull()
                ?.let { checkNotNull(entry(it)) { "Unreadable owner index row for $animal" } }
        }
}

// A terminal companion transaction can supersede an earlier journaled position, even across a crash.
private fun OwnerChange.replay(companions: SqlCompanions): OwnerChange =
    if (entry != null && companions.get(id)?.state == PetState.DECEASED) OwnerChange(id) else this

private fun OwnedAnimal.change(preserveSince: Boolean): OwnerChange {
    val truncated = name?.take(MAX_NAME)
    return OwnerChange(id, if (truncated == name) this else copy(name = truncated), preserveSince)
}

/** Call inside the same writer transaction as the companion reservation. */
internal fun indexedOwner(id: UUID): UUID? =
    Owners
        .select(Owners.owner)
        .where {
            Owners.animal eq id.toString()
        }.singleOrNull()
        ?.let { UUID.fromString(it[Owners.owner]) }

internal fun removeCompanionOwner(
    id: UUID,
    expected: UUID,
) {
    check(Owners.deleteWhere { (Owners.animal eq id.toString()) and (Owners.owner eq expected.toString()) } == 1)
}

private fun OwnerChange.originalSince(): Long? {
    val row = entry?.takeIf { preserveSince } ?: return null
    return Owners
        .select(Owners.owner, Owners.sinceTick)
        .where { Owners.animal eq row.id.toString() }
        .singleOrNull()
        ?.takeIf { it[Owners.owner] == row.owner.toString() }
        ?.get(Owners.sinceTick)
}

internal fun applyChange(
    change: OwnerChange,
    verify: Boolean,
) {
    val id = change.id.toString()
    val row = change.entry
    val since = change.originalSince()
    if (row == null) {
        Owners.deleteWhere { Owners.animal eq id }
    } else {
        Owners.upsert(onUpdateExclude = if (since != null) listOf(Owners.sinceTick) else null) {
            it[animal] = id
            it[owner] = row.owner.toString()
            it[sinceTick] = row.since
            it[species] = row.species.value
            it[name] = row.name
            it[world] = row.world?.toString()
            it[x] = row.x
            it[y] = row.y
            it[z] = row.z
        }
    }
    if (verify) {
        val actual = Owners.select(Owners.columns).where { Owners.animal eq id }.singleOrNull()
        val stored = actual?.let { checkNotNull(entry(it)) }
        val expected = if (since != null) row?.copy(since = since) else row
        check(stored == expected) { "Unconfirmed owner index recovery for $id" }
    }
}

private fun entry(row: org.jetbrains.exposed.v1.core.ResultRow): OwnedAnimal? =
    runCatching {
        OwnedAnimal(
            UUID.fromString(row[Owners.animal]),
            UUID.fromString(row[Owners.owner]),
            checkNotNull(NamespacedId.parse(row[Owners.species])),
            row[Owners.name],
            row[Owners.world]?.let(UUID::fromString),
            row[Owners.x],
            row[Owners.y],
            row[Owners.z],
            row[Owners.sinceTick],
        )
    }.getOrNull()
