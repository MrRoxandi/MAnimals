package dev.roxandi.manimals.modules.taming

import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.modules.taming.domain.TamingState
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

internal object TamingData : ModuleDataCodec<TamingState> {
    override val id = NamespacedId.of("taming")
    override val version = 1

    override fun encode(
        value: TamingState,
        into: PersistentDataContainer,
    ) {
        value.owner?.let { into.set(key("owner"), PersistentDataType.STRING, it.toString()) }
        into.set(key("trust"), PersistentDataType.DOUBLE, value.trust)
        into.set(key("last_check"), PersistentDataType.LONG, value.lastCheck)
        into.set(key("absent_since"), PersistentDataType.LONG, value.absentSince)
        into.set(key("last_treat"), PersistentDataType.LONG, value.lastTreat)
        into.set(key("break_count"), PersistentDataType.INTEGER, value.breakCount)
        into.set(key("break_at"), PersistentDataType.LONG, value.breakAt)
        into.set(key("flee_day"), PersistentDataType.LONG, value.fleeDay)
        into.set(key("last_hit"), PersistentDataType.LONG, value.lastHit)
        into.set(key("imprint_done"), PersistentDataType.BOOLEAN, value.imprintDone)
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): TamingState {
        val d = TamingState()
        return TamingState(
            owner =
                from.get(key("owner"), PersistentDataType.STRING)?.let {
                    requireNotNull(runCatching { UUID.fromString(it) }.getOrNull()) { "invalid owner" }
                },
            trust = from.getOrDefault(key("trust"), PersistentDataType.DOUBLE, d.trust),
            lastCheck = from.getOrDefault(key("last_check"), PersistentDataType.LONG, d.lastCheck),
            absentSince = from.getOrDefault(key("absent_since"), PersistentDataType.LONG, d.absentSince),
            lastTreat = from.getOrDefault(key("last_treat"), PersistentDataType.LONG, d.lastTreat),
            breakCount = from.getOrDefault(key("break_count"), PersistentDataType.INTEGER, d.breakCount),
            breakAt = from.getOrDefault(key("break_at"), PersistentDataType.LONG, d.breakAt),
            fleeDay = from.getOrDefault(key("flee_day"), PersistentDataType.LONG, d.fleeDay),
            lastHit = from.getOrDefault(key("last_hit"), PersistentDataType.LONG, d.lastHit),
            imprintDone = from.getOrDefault(key("imprint_done"), PersistentDataType.BOOLEAN, d.imprintDone),
        )
    }
}

private fun key(name: String): NamespacedKey = NamespacedKey("manimals", name)
