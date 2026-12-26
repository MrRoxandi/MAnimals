package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerIndex
import org.jetbrains.exposed.v1.core.Table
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
public class SqlOwnerIndex(
    private val database: Database,
    private val log: (String) -> Unit = {},
) : OwnerIndex {
    // Writer-confined: retain only the latest authoritative change per animal until commit.
    private val failed = mutableMapOf<UUID, JdbcTransaction.() -> Unit>()

    @Volatile
    private var unavailable = false

    override fun available(): Boolean = !unavailable && !database.writer.closed

    private fun queue(
        id: UUID,
        change: JdbcTransaction.() -> Unit,
    ) {
        database.writer.submit {
            runCatching { database.onWriter(change) }
                .onSuccess { failed.remove(id) }
                .onFailure {
                    failed[id] = change
                    unavailable = true
                    log("MAnimals: owner index write failed for $id; will retry on read: ${it.message}")
                }
        }
    }

    private fun <T> read(query: JdbcTransaction.() -> T): T =
        database.writer.call {
            val result =
                database.onWriter {
                    failed.values.forEach { it() }
                    query()
                }
            if (failed.isNotEmpty()) log("MAnimals: reconciled ${failed.size} owner index changes")
            failed.clear()
            unavailable = false
            result
        }

    override fun put(entry: OwnedAnimal) = write(entry, false)

    override fun position(entry: OwnedAnimal) = write(entry, true)

    private fun write(
        entry: OwnedAnimal,
        preserveSince: Boolean,
    ) {
        queue(entry.id) {
            val sameOwner =
                preserveSince &&
                    Owners
                        .select(Owners.owner)
                        .where { Owners.animal eq entry.id.toString() }
                        .singleOrNull()
                        ?.get(Owners.owner) == entry.owner.toString()
            Owners.upsert(onUpdateExclude = if (sameOwner) listOf(Owners.sinceTick) else null) {
                it[animal] = entry.id.toString()
                it[owner] = entry.owner.toString()
                it[sinceTick] = entry.since
                it[species] = entry.species.value
                it[name] = entry.name?.take(MAX_NAME)
                it[world] = entry.world?.toString()
                it[x] = entry.x
                it[y] = entry.y
                it[z] = entry.z
            }
        }
    }

    override fun remove(animal: UUID) {
        queue(animal) { Owners.deleteWhere { Owners.animal eq animal.toString() } }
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
                .mapNotNull(::entry)
                .firstOrNull()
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
}
