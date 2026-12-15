package dev.roxandi.manimals.modules.cosmetics

import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType

/** What an animal wears: a slot to the ids of its cosmetics, in the order they were put on. */
internal data class Worn(
    val slots: Map<String, List<String>> = emptyMap(),
)

internal object CosmeticsData : ModuleDataCodec<Worn> {
    override val id = NamespacedId.of("cosmetics")
    override val version = 1

    override fun encode(
        value: Worn,
        into: PersistentDataContainer,
    ) {
        val slots = into.adapterContext.newPersistentDataContainer()
        value.slots.filterValues { it.isNotEmpty() }.forEach { (slot, ids) ->
            slots.set(key(slot), PersistentDataType.LIST.strings(), ids)
        }
        into.set(key("slots"), PersistentDataType.TAG_CONTAINER, slots)
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): Worn {
        val slots = from.get(key("slots"), PersistentDataType.TAG_CONTAINER) ?: return Worn()
        return Worn(slots.keys.associate { it.key to slots.get(it, PersistentDataType.LIST.strings()).orEmpty() })
    }
}

private fun key(name: String): NamespacedKey = NamespacedKey("manimals", name)
