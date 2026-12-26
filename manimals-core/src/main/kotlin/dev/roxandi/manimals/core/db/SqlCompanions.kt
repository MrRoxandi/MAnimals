package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.NamespacedId
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.update
import java.util.UUID

internal enum class PetState { ACTIVE, DISMISSED, PENDING, DECEASED, RECOVERING }

internal data class PetRow(
    val id: UUID,
    val owner: UUID,
    val species: NamespacedId,
    val profile: String,
    val variant: String? = null,
    val key: String? = null,
    val buyer: UUID? = owner.takeIf { key != null },
    val body: UUID? = null,
    val revision: Long = 1,
    val ready: Long = 0,
    val state: PetState = PetState.DISMISSED,
    val character: UUID? = null,
    val buyerCharacter: UUID? = character.takeIf { key != null },
)

/** Metadata and native snapshots have separate reads. All calls run inside the single writer's transaction. */
internal class SqlCompanions(
    private val db: Database,
) : Table("companions") {
    private val animal = varchar("animal", 36)
    private val owner = varchar("owner", 36)
    private val species = varchar("species", 128)
    private val profile = varchar("profile", 128)
    private val variant = varchar("variant", 128).nullable()
    private val key = varchar("grant_key", 128).nullable()
    private val buyer = varchar("buyer", 36).nullable()
    private val character = varchar("owner_character", 36).nullable()
    private val buyerCharacter = varchar("buyer_character", 36).nullable()
    private val body = varchar("body", 36).nullable()
    private val revision = long("revision")
    private val ready = long("ready_at")
    private val status = varchar("status", 16)
    private val bytes = binary("data").nullable()
    private val metadata = columns - bytes

    fun <T> submit(
        work: () -> T,
        done: (Result<T>) -> Unit,
    ) {
        db.writer.submit { done(runCatching { db.onWriter { work() } }) }
    }

    fun all(): List<PetRow> = select(metadata).map(::row)

    fun owned(id: UUID): List<PetRow> = select(metadata).where { owner eq id.toString() }.map(::row)

    fun get(id: UUID): PetRow? = select(metadata).where { animal eq id.toString() }.singleOrNull()?.let(::row)

    fun byKey(value: String): PetRow? = select(metadata).where { key eq value }.singleOrNull()?.let(::row)

    fun data(id: UUID): ByteArray? = select(bytes).where { animal eq id.toString() }.singleOrNull()?.get(bytes)

    fun discard(pending: PetRow): Boolean =
        deleteWhere { (animal eq pending.id.toString()) and (revision eq pending.revision) } == 1

    fun replace(
        previous: PetRow?,
        next: PetRow,
        data: ByteArray? = null,
    ): Boolean {
        if (previous == null) {
            val available = get(next.id) == null && next.key?.let(::byKey) == null
            if (available) insert { write(it, next, data) }
            return available
        }
        return update({ (animal eq previous.id.toString()) and (revision eq previous.revision) }) {
            write(it, next, data)
        } == 1
    }

    private fun write(
        statement: UpdateBuilder<*>,
        next: PetRow,
        data: ByteArray?,
    ) {
        statement[animal] = next.id.toString()
        statement[owner] = next.owner.toString()
        statement[species] = next.species.value
        statement[profile] = next.profile
        statement[variant] = next.variant
        statement[key] = next.key
        statement[buyer] = next.buyer?.toString()
        statement[character] = next.character?.toString()
        statement[buyerCharacter] = next.buyerCharacter?.toString()
        statement[body] = next.body?.toString()
        statement[revision] = next.revision
        statement[ready] = next.ready
        statement[status] = next.state.name
        if (data != null) statement[bytes] = data
    }

    private fun row(r: ResultRow) =
        PetRow(
            UUID.fromString(r[animal]),
            UUID.fromString(r[owner]),
            checkNotNull(NamespacedId.parse(r[species])),
            r[profile],
            r[variant],
            r[key],
            r[buyer]?.let(UUID::fromString),
            r[body]?.let(UUID::fromString),
            r[revision],
            r[ready],
            PetState.valueOf(r[status]),
            r[character]?.let(UUID::fromString),
            r[buyerCharacter]?.let(UUID::fromString),
        )
}
