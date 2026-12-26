package dev.roxandi.manimals.modules.skins

import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType

/** The skins an animal owns, and whether its rare colour was rolled already (R-SKIN-02). */
internal data class SkinState(
    val owned: Set<String> = emptySet(),
    val rolled: Boolean = false,
    val temporary: Map<String, Long> = emptyMap(),
)

internal object SkinsData : ModuleDataCodec<SkinState> {
    override val id = NamespacedId.of("skins")
    override val version = 2

    override fun encode(
        value: SkinState,
        into: PersistentDataContainer,
    ) {
        into.set(key("owned"), PersistentDataType.LIST.strings(), value.owned.sorted())
        into.set(key("rolled"), PersistentDataType.BOOLEAN, value.rolled)
        into.set(key("temporary"), PersistentDataType.LIST.strings(), value.temporary.map { "${it.key}|${it.value}" })
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): SkinState =
        SkinState(
            owned = from.get(key("owned"), PersistentDataType.LIST.strings()).orEmpty().toSet(),
            rolled = from.get(key("rolled"), PersistentDataType.BOOLEAN) ?: false,
            temporary =
                if (version < 2) {
                    emptyMap()
                } else {
                    from.get(key("temporary"), PersistentDataType.LIST.strings()).orEmpty().associate {
                        it.substringBeforeLast('|') to it.substringAfterLast('|').toLong()
                    }
                },
        )
}

private fun key(name: String): NamespacedKey = NamespacedKey("manimals", name)
