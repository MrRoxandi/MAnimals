package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.NamespacedId
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Path
import java.util.UUID

private const val MAX_DEATH_BYTES = 32L * 1024 * 1024

/** The live binding and the exact reservation that its death may have interrupted. */
internal class CompanionDeath(
    val source: PetRow,
    val reservation: PetRow?,
    state: PetState,
    ready: Long,
    val snapshot: ByteArray?,
) {
    val next = source.copy(body = null, revision = source.revision + 2, state = state, ready = ready)

    init {
        require(source.body != null && source.state in setOf(PetState.ACTIVE, PetState.PENDING))
        require(reservation == null || (reservation.id == source.id && reservation.state == PetState.PENDING))
        require(state in setOf(PetState.RECOVERING, PetState.DECEASED, PetState.PENDING))
        require((snapshot != null) == (state == PetState.RECOVERING))
    }

    fun commit(table: SqlCompanions) {
        val id = next.id
        val current = checkNotNull(table.get(id))
        val terminal = next.state == PetState.DECEASED
        // A crash after commit can leave a file. Confirm the result without repeating any writes.
        if (current != next) {
            check(current == source || current == reservation) { "Unexpected companion binding or revision for $id" }
            check(indexedOwner(id) == next.owner) { "Unexpected owner for $id" }
            check(table.replace(current, next, snapshot))
            if (terminal) removeCompanionOwner(id, next.owner)
        }
        check(table.get(id) == next && indexedOwner(id) == next.owner.takeUnless { terminal })
        if (snapshot != null) check(snapshot.contentEquals(table.data(id)))
    }
}

internal class DeathRecovery(
    directory: Path,
    target: UUID,
) : RecoveryFiles(directory, target, MAX_DEATH_BYTES) {
    fun save(death: CompanionDeath) =
        save(death.next.id) { out ->
            out.row(death.source)
            out.writeBoolean(death.reservation != null)
            death.reservation?.let { out.row(it) }
            out.writeUTF(death.next.state.name)
            out.writeLong(death.next.ready)
            death.snapshot?.let(out::write)
        }

    fun load(consume: (CompanionDeath) -> Unit) =
        forEach { id, input ->
            val source = input.row(id)
            val reservation = if (input.readBoolean()) input.row(id) else null
            val state = PetState.valueOf(input.readUTF())
            val ready = input.readLong()
            val snapshot = if (input.available() == 0) null else input.readAllBytes()
            consume(CompanionDeath(source, reservation, state, ready, snapshot))
        }

    private fun DataOutputStream.row(row: PetRow) {
        writeUTF(row.owner.toString())
        writeUTF(row.species.value)
        writeUTF(row.profile)
        writeUTF(row.variant.orEmpty())
        writeUTF(row.key.orEmpty())
        writeUTF(row.buyer?.toString().orEmpty())
        writeUTF(row.body?.toString().orEmpty())
        writeLong(row.revision)
        writeLong(row.ready)
        writeUTF(row.state.name)
        writeUTF(row.character?.toString().orEmpty())
        writeUTF(row.buyerCharacter?.toString().orEmpty())
    }

    private fun DataInputStream.row(id: UUID): PetRow =
        PetRow(
            id,
            UUID.fromString(readUTF()),
            requireNotNull(NamespacedId.parse(readUTF())),
            readUTF(),
            readUTF().ifEmpty { null },
            readUTF().ifEmpty { null },
            uuid(),
            uuid(),
            readLong(),
            readLong(),
            PetState.valueOf(readUTF()),
            uuid(),
            uuid(),
        )

    private fun DataInputStream.uuid() = readUTF().ifEmpty { null }?.let(UUID::fromString)
}
