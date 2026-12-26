package dev.roxandi.manimals.modules.products

import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType

internal class ProductProgress(
    val period: Long,
    val progress: Long,
    val sinceAction: Long,
    val mean: Double,
    val span: Long,
)

internal object ProductData : ModuleDataCodec<Map<String, ProductProgress>> {
    override val id = NamespacedId.of("products")
    override val version = 1
    private val name = NamespacedKey("manimals", "product")
    private val timers = NamespacedKey("manimals", "timers")
    private const val FIELDS = 5

    override fun encode(
        value: Map<String, ProductProgress>,
        into: PersistentDataContainer,
    ) {
        value.entries.forEachIndexed { index, (key, state) ->
            val row = into.adapterContext.newPersistentDataContainer()
            val data = with(state) { longArrayOf(period, progress, sinceAction, mean.toBits(), span) }
            row.set(name, PersistentDataType.STRING, key)
            row.set(timers, PersistentDataType.LONG_ARRAY, data)
            into.set(NamespacedKey("manimals", index.toString()), PersistentDataType.TAG_CONTAINER, row)
        }
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): Map<String, ProductProgress> =
        from.keys.associate { key ->
            val row = requireNotNull(from.get(key, PersistentDataType.TAG_CONTAINER))
            val data = requireNotNull(row.get(timers, PersistentDataType.LONG_ARRAY))
            require(data.size == FIELDS)
            val (period, progress, since, bits, span) = data
            require(period >= 0 && progress in 0 until period.coerceAtLeast(1))
            require(since >= 0 && span >= 0 && Double.fromBits(bits).isFinite())
            requireNotNull(row.get(name, PersistentDataType.STRING)) to
                ProductProgress(period, progress, since, Double.fromBits(bits), span)
        }
}
