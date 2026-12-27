package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.api.CompanionSection
import dev.roxandi.manimals.api.HomeAnchor
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.modules.ownership.domain.OwnershipState
import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

internal object OwnershipData : CompanionSection<OwnershipState> {
    override val id = NamespacedId.of("ownership")
    override val version = 1

    override fun assign(
        value: OwnershipState?,
        previous: UUID?,
        owner: UUID,
        trust: Double,
        tick: Long,
    ): OwnershipState = if (previous == owner && value != null) value else OwnershipState(name = value?.name)

    override fun encode(
        value: OwnershipState,
        into: PersistentDataContainer,
    ) {
        value.name?.let { into.set(key("name"), PersistentDataType.STRING, it) }
        value.home?.let { home ->
            val point = into.adapterContext.newPersistentDataContainer()
            point.set(key("animal"), PersistentDataType.STRING, home.animal.toString())
            point.set(key("owner"), PersistentDataType.STRING, home.owner.toString())
            point.set(key("world"), PersistentDataType.STRING, home.world.toString())
            point.set(key("assignment"), PersistentDataType.STRING, home.assignment.toString())
            point.set(key("x"), PersistentDataType.INTEGER, home.x)
            point.set(key("y"), PersistentDataType.INTEGER, home.y)
            point.set(key("z"), PersistentDataType.INTEGER, home.z)
            home.region?.let { point.set(key("region"), PersistentDataType.STRING, it) }
            into.set(key("home"), PersistentDataType.TAG_CONTAINER, point)
        }
        val access = into.adapterContext.newPersistentDataContainer()
        value.access.forEach { (player, rights) ->
            access.set(key(player.toString()), PersistentDataType.LIST.strings(), rights.sorted())
        }
        into.set(key("access"), PersistentDataType.TAG_CONTAINER, access)
    }

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): OwnershipState {
        val access = from.get(key("access"), PersistentDataType.TAG_CONTAINER)
        return OwnershipState(
            access =
                access?.keys.orEmpty().associate { entry ->
                    val player =
                        requireNotNull(runCatching { UUID.fromString(entry.key) }.getOrNull()) { "invalid access" }
                    player to access!!.get(entry, PersistentDataType.LIST.strings()).orEmpty().toSet()
                },
            name = from.get(key("name"), PersistentDataType.STRING),
            home = from.get(key("home"), PersistentDataType.TAG_CONTAINER)?.let(::home),
        )
    }

    private fun home(point: PersistentDataContainer): HomeAnchor {
        fun id(field: String) = UUID.fromString(requireNotNull(point.get(key(field), PersistentDataType.STRING)))

        fun coordinate(field: String) = requireNotNull(point.get(key(field), PersistentDataType.INTEGER))
        return HomeAnchor(
            id("animal"),
            id("owner"),
            id("world"),
            coordinate("x"),
            coordinate("y"),
            coordinate("z"),
            point.get(key("region"), PersistentDataType.STRING),
            id("assignment"),
        )
    }
}

private fun key(name: String): NamespacedKey = NamespacedKey("manimals", name)
