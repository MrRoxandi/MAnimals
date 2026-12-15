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
)

internal object SkinsData : ModuleDataCodec<SkinState> {
    override val id = NamespacedId.of("skins")
    override val version = 1

    override fun encode(
        value: SkinState,
        into: PersistentDataContainer,
    ) {
        into.set(key("owned"), PersistentDataType.LIST.strings(), value.owned.sorted())
        into.set(key("rolled"), PersistentDataType.BOOLEAN, value.rolled)
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): SkinState =
        SkinState(
            owned = from.get(key("owned"), PersistentDataType.LIST.strings()).orEmpty().toSet(),
            rolled = from.get(key("rolled"), PersistentDataType.BOOLEAN) ?: false,
        )
}

private fun key(name: String): NamespacedKey = NamespacedKey("manimals", name)
