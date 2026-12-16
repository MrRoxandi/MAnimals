package dev.roxandi.manimals.modules.shared

import org.bukkit.World
import org.bukkit.entity.Entity
import org.mockbukkit.mockbukkit.ServerMock

/** MockBukkit does not model region ownership. Tests can move an entity or a chunk out of reach. */
internal class RegionServer : ServerMock() {
    var local = true
    var localChunk = true

    override fun isOwnedByCurrentRegion(entity: Entity): Boolean = local

    override fun isOwnedByCurrentRegion(
        world: World,
        chunkX: Int,
        chunkZ: Int,
    ): Boolean = localChunk
}
