package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.ModuleDataCodec
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataAdapterContext
import org.bukkit.persistence.PersistentDataType

private val VERSION = NamespacedKey("manimals", "version")
private val DATA = NamespacedKey("manimals", "data")

/**
 * The value [codec] saved on this animal, or null when it saved none. A section of a newer format than the codec
 * knows, or without a readable version, throws [IllegalArgumentException]; the section itself stays as it is.
 */
public fun <T : Any> Individual.read(codec: ModuleDataCodec<T>): T? {
    val section = sections[codec.id] ?: return null
    val version = section.get(VERSION, PersistentDataType.INTEGER)
    val data = section.get(DATA, PersistentDataType.TAG_CONTAINER)
    require(version != null && data != null && version in 1..codec.version) {
        "cannot read the data of ${codec.id}: format $version, the codec reads up to ${codec.version}"
    }
    return codec.decode(version, data)
}

/**
 * This animal with [value] saved by [codec] in its current format. A section of a newer format is not overwritten:
 * the call throws [IllegalArgumentException].
 */
public fun <T : Any> Individual.with(
    codec: ModuleDataCodec<T>,
    value: T,
    context: PersistentDataAdapterContext,
): Individual {
    val stored = sections[codec.id]?.get(VERSION, PersistentDataType.INTEGER) ?: 0
    require(stored <= codec.version) { "the data of ${codec.id} has the newer format $stored" }
    val data = context.newPersistentDataContainer()
    codec.encode(value, data)
    val section = context.newPersistentDataContainer()
    section.set(VERSION, PersistentDataType.INTEGER, codec.version)
    section.set(DATA, PersistentDataType.TAG_CONTAINER, data)
    return copy(sections = sections + (codec.id to section))
}
