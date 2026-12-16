package dev.roxandi.manimals.core.scheduler

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.util.BoundingBox
import kotlin.math.floor

private const val CHUNK_SIZE = 16.0

/** Point-centred queries for modules. Never ask a region to enumerate another region's entity index. */
public fun nearbyEntities(
    at: Location,
    radius: Double,
): Collection<Entity> =
    if (regionized) {
        ownedEntities(Bukkit.getServer(), at.world, BoundingBox.of(at, radius, radius, radius))
    } else {
        at.world.getNearbyEntities(at, radius, radius, radius)
    }

/** Entity queries expand the body's box rather than the point at its feet, and exclude the body itself. */
internal fun Entity.nearby(radius: Double): Collection<Entity> =
    if (regionized) {
        ownedEntities(server, world, boundingBox.expand(radius)).filterNot { it === this }
    } else {
        getNearbyEntities(radius, radius, radius)
    }

internal fun nearbyPlayers(
    at: Location,
    radius: Double,
): Collection<Player> {
    if (!regionized) return at.world.getNearbyPlayers(at, radius)
    // LOD radii can cover hundreds of chunks. Check ownership before asking a player for its world or position.
    return ownedPlayers(Bukkit.getServer(), at.world, BoundingBox.of(at, radius, radius, radius))
}

internal fun ownedPlayers(
    server: Server,
    world: World,
    box: BoundingBox,
): List<Player> =
    server.onlinePlayers.filter {
        server.isOwnedByCurrentRegion(it) && it.world == world && box.overlaps(it.boundingBox)
    }

private fun chunk(block: Double): Int = floor(block / CHUNK_SIZE).toInt()

internal fun ownedEntities(
    server: Server,
    world: World,
    box: BoundingBox,
): List<Entity> {
    val result = ArrayList<Entity>()
    for (x in chunk(box.minX)..chunk(box.maxX)) {
        for (z in chunk(box.minZ)..chunk(box.maxZ)) {
            if (!server.isOwnedByCurrentRegion(world, x, z) || !world.isChunkLoaded(x, z)) continue
            val current = world.getChunkAt(x, z)
            if (current.isEntitiesLoaded) {
                current.entities.filterTo(result) { server.isOwnedByCurrentRegion(it) && box.overlaps(it.boundingBox) }
            }
        }
    }
    return result
}

/** Two owned endpoints need not imply ownership of all intervening chunks. */
internal fun Entity.ownsSightLine(target: Entity): Boolean {
    if (!regionized) return true
    val from = location
    val to = target.location
    return from.world == to.world &&
        server.isOwnedByCurrentRegion(
            from.world,
            chunk(minOf(from.x, to.x)),
            chunk(minOf(from.z, to.z)),
            chunk(maxOf(from.x, to.x)),
            chunk(maxOf(from.z, to.z)),
        )
}
