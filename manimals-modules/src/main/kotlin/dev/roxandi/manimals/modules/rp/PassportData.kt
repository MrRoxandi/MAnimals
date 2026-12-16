package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

internal data class Passport(
    val brand: UUID? = null,
    val serial: UUID? = null,
    val entries: List<String> = emptyList(),
)

internal object PassportData : ModuleDataCodec<Passport> {
    override val id = NamespacedId.of("rp-documents")
    override val version = 1
    val seal = NamespacedKey("manimals", "passport")
    private val rows = PersistentDataType.LIST.strings()

    override fun encode(
        value: Passport,
        into: PersistentDataContainer,
    ) {
        val header = listOf(value.brand?.toString().orEmpty(), value.serial?.toString().orEmpty())
        into.set(seal, rows, header + value.entries)
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): Passport {
        require(version == this.version)
        val data = requireNotNull(from.get(seal, rows))
        require(data.size >= 2)
        return Passport(data.first().uuid(), data[1].uuid(), data.drop(2))
    }

    private fun String.uuid() = takeIf(String::isNotEmpty)?.let(UUID::fromString)
}
