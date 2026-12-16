package dev.roxandi.manimals.modules.cosmetics

import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.LeatherArmorMeta
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.util.Base64

/** What an animal wears: a slot to the ids of its cosmetics, in the order they were put on. */
internal data class Worn(
    val slots: Map<String, List<String>> = emptyMap(),
)

internal object CosmeticsData : ModuleDataCodec<Worn> {
    override val id = NamespacedId.of("cosmetics")
    override val version = 2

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

// Keep the v1 ref;rgb prefix. Old entries have no snapshot and are rebuilt through the item provider.
@Suppress("DEPRECATION")
internal fun snapshot(
    ref: String,
    item: ItemStack,
): String {
    val meta = item.itemMeta
    val color =
        (meta as? LeatherArmorMeta)
            ?.color
            ?.asRGB()
            ?.toString(16)
            .orEmpty()
    val bytes = item.clone().apply { amount = 1 }.serializeAsBytes()
    val model = meta?.itemModel?.toString().orEmpty()
    val custom =
        meta
            ?.takeIf { it.hasCustomModelData() }
            ?.customModelData
            ?.toString()
            .orEmpty()
    return "$ref;$color;$model;$custom;${Base64.getEncoder().encodeToString(bytes)}"
}

internal const val ENTRY_FIELDS = 5

internal fun restore(entry: String): ItemStack? =
    entry.split(';', limit = ENTRY_FIELDS).getOrNull(ENTRY_FIELDS - 1)?.let {
        ItemStack.deserializeBytes(Base64.getDecoder().decode(it))
    }

private fun key(name: String): NamespacedKey = NamespacedKey("manimals", name)
