package dev.roxandi.manimals.core.db

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import java.util.zip.CRC32

private const val VERSION = 1
private const val MAX_RECORD_BYTES = 4096L

/** A null entry is a confirmed removal. The writer serializes replacements and SQL commits. */
internal data class OwnerChange(
    val id: UUID,
    val entry: OwnedAnimal? = null,
    val preserveSince: Boolean = false,
) {
    fun after(previous: OwnerChange?): OwnerChange {
        if (previous == null || !preserveSince || entry == null) return this
        val prior = previous.entry
        return if (entry.owner == prior?.owner) {
            copy(entry = entry.copy(since = prior.since), preserveSince = previous.preserveSince)
        } else {
            copy(preserveSince = false)
        }
    }
}

/** One local record per unresolved animal. A partial write or mismatched database requires operator intervention. */
internal class OwnerRecovery(
    private val directory: Path,
    private val target: UUID,
) {
    private fun path(id: UUID): Path = directory.resolve("$id.pending")

    fun load(): Map<UUID, OwnerChange> {
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) return emptyMap()
        require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) { "Invalid recovery directory: $directory" }
        return Files.newDirectoryStream(directory).use { files ->
            files.associate { file ->
                require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) <= MAX_RECORD_BYTES)
                val change = decode(Files.readAllBytes(file))
                require(file == path(change.id)) { "Unexpected owner recovery file: $file" }
                change.id to change
            }
        }
    }

    fun save(change: OwnerChange) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(VERSION)
            out.writeUTF(target.toString())
            out.writeUTF(change.id.toString())
            out.writeBoolean(change.preserveSince)
            change.entry?.let { row ->
                out.writeUTF(row.owner.toString())
                out.writeUTF(row.species.value)
                out.writeBoolean(row.name != null)
                row.name?.let(out::writeUTF)
                out.writeUTF(row.world?.toString().orEmpty())
                out.writeDouble(row.x)
                out.writeDouble(row.y)
                out.writeDouble(row.z)
                out.writeLong(row.since)
            }
            out.writeLong(CRC32().apply { update(bytes.toByteArray()) }.value)
        }
        Files.createDirectories(directory)
        require(!Files.isSymbolicLink(directory)) { "Invalid recovery directory: $directory" }
        val temp = Files.createTempFile(directory, change.id.toString(), ".tmp")
        Files.write(temp, bytes.toByteArray(), StandardOpenOption.SYNC)
        Files.move(temp, path(change.id), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun clear(id: UUID) {
        Files.delete(path(id))
    }

    private fun decode(bytes: ByteArray): OwnerChange {
        val size = bytes.size - Long.SIZE_BYTES
        val input = DataInputStream(bytes.inputStream())
        require(input.readInt() == VERSION && input.readUTF() == target.toString()) { "Wrong owner recovery target" }
        val id = UUID.fromString(input.readUTF())
        val preserve = input.readBoolean()
        val row =
            if (input.available() == Long.SIZE_BYTES) {
                null
            } else {
                OwnedAnimal(
                    id,
                    UUID.fromString(input.readUTF()),
                    requireNotNull(NamespacedId.parse(input.readUTF())),
                    if (input.readBoolean()) input.readUTF() else null,
                    input.readUTF().takeIf { it.isNotEmpty() }?.let(UUID::fromString),
                    input.readDouble(),
                    input.readDouble(),
                    input.readDouble(),
                    input.readLong(),
                )
            }
        val checksum = CRC32().apply { update(bytes, 0, size) }.value
        require(input.readLong() == checksum && input.available() == 0) { "Damaged owner recovery record for $id" }
        return OwnerChange(id, row, preserve)
    }
}
