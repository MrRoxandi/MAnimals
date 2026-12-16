package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.modules.rp.domain.Memories
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

internal object MemoryData : ModuleDataCodec<Memories> {
    override val id = NamespacedId.of("rp-memory")
    override val version = 1
    private val records = NamespacedKey("manimals", "records")
    private val list = PersistentDataType.LIST.strings()

    override fun encode(
        value: Memories,
        into: PersistentDataContainer,
    ) {
        val rows =
            buildList {
                value.scores.forEach { (id, score) -> add("score:$id:$score") }
                value.until.forEach { (id, tick) -> add("until:$id:$tick") }
                value.scars.forEach { add("scar:$it") }
            }
        into.set(records, list, rows)
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): Memories {
        require(version == this.version)
        val data = Memories()
        requireNotNull(from.get(records, list)).forEach { row ->
            val value = row.substringAfter(':')
            when (row.substringBefore(':')) {
                "score" -> {
                    val score = value.substringAfter(':').toDouble()
                    require(score in -1.0..1.0)
                    data.scores[UUID.fromString(value.substringBefore(':'))] = score
                }

                "until" -> {
                    data.until[UUID.fromString(value.substringBefore(':'))] = value.substringAfter(':').toLong()
                }

                "scar" -> {
                    data.scars.add(value)
                }

                else -> {
                    throw IllegalArgumentException("Invalid memory record")
                }
            }
        }
        return data
    }
}
