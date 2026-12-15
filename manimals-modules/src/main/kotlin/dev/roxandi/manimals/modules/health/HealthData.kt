package dev.roxandi.manimals.modules.health

import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType

internal data class HealthState(
    val unloadedAge: Long = 0,
    val riskDay: Long = -1,
    val illnesses: Map<String, Illness> = emptyMap(),
    val treatments: Long = 0,
    val inbreeding: Double? = null,
)

internal data class Illness(
    val lastDamage: Long,
    val lastSpread: Long,
)

internal object HealthData : ModuleDataCodec<HealthState> {
    override val id = NamespacedId.of("health")
    override val version = 1

    override fun encode(
        value: HealthState,
        into: PersistentDataContainer,
    ) {
        into.set(key("unloaded_age"), PersistentDataType.LONG, value.unloadedAge)
        into.set(key("risk_day"), PersistentDataType.LONG, value.riskDay)
        into.set(key("treatments"), PersistentDataType.LONG, value.treatments)
        value.inbreeding?.let { into.set(key("inbreeding"), PersistentDataType.DOUBLE, it) }
        val illnesses = into.adapterContext.newPersistentDataContainer()
        value.illnesses.forEach { (id, progress) ->
            illnesses.set(key(id), PersistentDataType.LONG_ARRAY, longArrayOf(progress.lastDamage, progress.lastSpread))
        }
        into.set(key("illnesses"), PersistentDataType.TAG_CONTAINER, illnesses)
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): HealthState {
        val illnesses = from.get(key("illnesses"), PersistentDataType.TAG_CONTAINER)
        return HealthState(
            from.getOrDefault(key("unloaded_age"), PersistentDataType.LONG, 0L),
            from.getOrDefault(key("risk_day"), PersistentDataType.LONG, -1L),
            illnesses?.keys.orEmpty().associate { key ->
                val value = illnesses?.get(key, PersistentDataType.LONG_ARRAY)
                require(value?.size == 2) { "invalid health data for $key" }
                key.key to Illness(value[0], value[1])
            },
            from.getOrDefault(key("treatments"), PersistentDataType.LONG, 0L),
            from.get(key("inbreeding"), PersistentDataType.DOUBLE),
        )
    }
}

private fun key(name: String): NamespacedKey = NamespacedKey("manimals", name)
