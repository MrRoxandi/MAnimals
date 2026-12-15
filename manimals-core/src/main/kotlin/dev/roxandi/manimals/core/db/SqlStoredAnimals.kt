package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.StoredAnimal
import dev.roxandi.manimals.api.StoredAnimals
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import java.util.UUID

private const val MAX_NAME = 64

private object Stored : Table("stored_animals") {
    val token = varchar("token", 36)
    val owner = varchar("owner", 36)
    val species = varchar("species", 128)
    val name = varchar("name", MAX_NAME).nullable()
    val data = blob("data")
    val tick = long("tick")
    override val primaryKey = PrimaryKey(token)
}

/** The table `stored_animals`. Reads and writes share one writer thread, so [take] cannot give an animal out twice. */
public class SqlStoredAnimals(
    private val database: Database,
) : StoredAnimals {
    override fun put(entry: StoredAnimal): Boolean =
        runCatching {
            database.read {
                Stored.insert {
                    it[token] = entry.token.toString()
                    it[owner] = entry.owner.toString()
                    it[species] = entry.species.value
                    it[name] = entry.name?.take(MAX_NAME)
                    it[data] =
                        org.jetbrains.exposed.v1.core.statements.api
                            .ExposedBlob(entry.data)
                    it[tick] = entry.tick
                }
            }
        }.isSuccess

    override fun take(token: UUID): StoredAnimal? =
        database.read {
            val found =
                Stored
                    .select(
                        Stored.columns,
                    ).where { Stored.token eq token.toString() }
                    .mapNotNull(::entry)
                    .firstOrNull()
            val removed = Stored.deleteWhere { Stored.token eq token.toString() }
            found.takeIf { removed == 1 }
        }

    override fun get(token: UUID): StoredAnimal? =
        database.read {
            Stored
                .select(Stored.columns)
                .where { Stored.token eq token.toString() }
                .mapNotNull(::entry)
                .firstOrNull()
        }

    override fun of(owner: UUID): List<StoredAnimal> =
        database.read {
            Stored
                .select(
                    Stored.columns,
                ).where { Stored.owner eq owner.toString() }
                .orderBy(Stored.tick)
                .mapNotNull(::entry)
        }

    private fun entry(row: ResultRow): StoredAnimal? =
        runCatching {
            StoredAnimal(
                UUID.fromString(row[Stored.token]),
                UUID.fromString(row[Stored.owner]),
                checkNotNull(NamespacedId.parse(row[Stored.species])),
                row[Stored.name],
                row[Stored.data].bytes,
                row[Stored.tick],
            )
        }.getOrNull()
}
