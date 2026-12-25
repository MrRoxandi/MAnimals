package dev.roxandi.manimals.core.stations

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registry
import dev.roxandi.manimals.api.StationType
import dev.roxandi.manimals.api.StationUse
import dev.roxandi.manimals.core.scheduler.regionized
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.entity.Entity
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor

// R-TIME-02: a real hour of game time.
private const val TICKS_PER_HOUR = 72_000.0

// A station holds at most a full load of dirt (R-STN-03).
private const val FULL_DIRT = 1.0

// The game time an animal gathers before it looks for its home station: a minute, not every turn (R-STN-03).
private const val DIRT_EVERY = 1_200L

private const val CHUNK = 16

/** A column of the index, so that a search walks the chunks of its radius, never the blocks (R-STN-01). */
internal data class StationChunk(
    val world: UUID,
    val x: Int,
    val z: Int,
) {
    companion object {
        fun of(location: Location): StationChunk =
            StationChunk(location.world.uid, floor(location.x / CHUNK).toInt(), floor(location.z / CHUNK).toInt())
    }
}

/** The place of a station, exact enough to find it again in its chunk. */
internal data class StationKey(
    val chunk: StationChunk,
    val x: Int,
    val y: Int,
    val z: Int,
)

/** One station of the world: a registered type and the block that is it. */
internal class Station(
    val type: StationType,
    val at: Location,
    val index: Stations,
) {
    val key: StationKey = StationKey(StationChunk.of(at), at.blockX, at.blockY, at.blockZ)

    val use: StationUse get() = type.use
}

/**
 * The index of the stations of the world, by chunk (R-STN-01). It is filled and emptied by the block events, so a
 * search reads the memory and never scans blocks; the core finds the stations of a radius from here, on the thread of
 * the animal or of the region (R-SIM-10). The dirt of a home station is kept here too (R-STN-03).
 */
@Suppress("TooManyFunctions")
public class Stations(
    private val types: () -> Registry<StationType>,
    private val settings: () -> StationSettings,
    private val log: (String) -> Unit = {},
) {
    private val chunks = ConcurrentHashMap<StationChunk, List<Station>>()

    // TODO(Q-220): the index and the dirt live in memory only; a station placed before the plugin or in an unloaded
    // chunk is missing until it is placed again, and a restart forgets the dirt.
    private val dirt = ConcurrentHashMap<StationKey, Double>()

    // The game time of each animal that was not yet spent on the dirt of a stall.
    private val unspent = ConcurrentHashMap<UUID, Long>()

    private val warned = ConcurrentHashMap.newKeySet<String>()

    /** R-STN-01: the radius of a search that does not say one. */
    val searchRadius: Double get() = settings().searchRadius

    /** The quality of a drink of water, 1…5. */
    val waterQuality: Int get() = settings().waterQuality

    /** R-STN-01: [block] became a station when it is a block of `stations.blocks` and a module registered its type. */
    fun placed(block: Block) {
        val type = typeOf(block.type) ?: return
        add(type, block.location)
    }

    internal fun cauldronChanged(
        block: Block,
        material: Material,
    ) {
        val type = typeOf(material)
        if (stationAt(block)?.type == type) return
        broken(block)
        if (type != null) add(type, block.location)
    }

    /** A station placed in a test or by an addon; the same place replaces the old station. */
    internal fun add(
        type: StationType,
        at: Location,
    ) {
        val station = Station(type, at.clone(), this)
        chunks.compute(station.key.chunk) { _, list -> list.orEmpty().filterNot { it.key == station.key } + station }
    }

    /** R-STN-01: [block] is no longer a station. */
    fun broken(block: Block) {
        val key = StationKey(StationChunk.of(block.location), block.x, block.y, block.z)
        chunks.computeIfPresent(key.chunk) { _, list -> list.filterNot { it.key == key }.ifEmpty { null } }
        dirt.remove(key)
    }

    /** The station that is exactly [block], or null. */
    internal fun stationAt(block: Block): Station? {
        val key = StationKey(StationChunk.of(block.location), block.x, block.y, block.z)
        return chunks[key.chunk]?.firstOrNull { it.key == key }
    }

    /** R-STN-01: the closest station of [radius] blocks around [where], from the loaded chunks only. */
    internal fun nearest(
        where: Location,
        radius: Double,
        type: String? = null,
        use: StationUse? = null,
    ): Station? {
        var best: Station? = null
        var closest = radius * radius
        forEachAround(where, radius) { station ->
            if (!station.matches(type) || (use != null && station.use != use)) return@forEachAround
            val distance = station.at.distanceSquared(where)
            if (distance <= closest) {
                closest = distance
                best = station
            }
        }
        return best
    }

    /** R-STN-03: the animals near [body] dirty its home station by the game time of the turn. */
    fun simulate(
        body: Entity,
        elapsed: Long,
    ) {
        val rate = settings().dirtPerAnimalHour
        val owed = if (rate > 0 && elapsed > 0) unspent.merge(body.uniqueId, elapsed, Long::plus) ?: 0L else 0L
        if (owed < DIRT_EVERY) return
        unspent.remove(body.uniqueId)
        nearest(body.location, searchRadius, use = StationUse.HOME)?.let { addDirt(it, rate * owed / TICKS_PER_HOUR) }
    }

    /** The animal of [id] died: the time it still owed to a stall is of no use. */
    fun forget(id: UUID) {
        unspent.remove(id)
    }

    /** The dirt of [station], 0…1. */
    internal fun dirt(station: Station): Double = dirt[station.key] ?: 0.0

    /** Adds [amount] of dirt to [station], kept in 0…1. */
    internal fun addDirt(
        station: Station,
        amount: Double,
    ) {
        if (amount <= 0) return
        dirt.merge(station.key, amount) { old, added -> (old + added).coerceAtMost(FULL_DIRT) }
    }

    /** R-STN-03: cleans [station]; false when it was clean already. */
    internal fun clean(station: Station): Boolean = dirt.remove(station.key)?.let { it > 0 } ?: false

    private fun typeOf(material: Material): StationType? {
        // TODO(Q-173): furniture of CraftEngine is not a block, so it cannot be a station yet.
        val path = settings().blocks[material.key.toString()] ?: return null
        val id = NamespacedId.parse(if (':' in path) path else "${NamespacedId.DEFAULT_NAMESPACE}:$path")
        val type = id?.let { types().get(it) }
        if (type == null && warned.add(path)) {
            log("MAnimals: stations.blocks names the station $path, which no module registers")
        }
        return type
    }

    private fun forEachAround(
        where: Location,
        radius: Double,
        action: (Station) -> Unit,
    ) {
        val center = StationChunk.of(where)
        val reach = (radius / CHUNK).toInt() + 1
        for (x in center.x - reach..center.x + reach) {
            for (z in center.z - reach..center.z + reach) {
                if (regionized && !Bukkit.isOwnedByCurrentRegion(where.world, x, z)) continue
                chunks[StationChunk(center.world, x, z)].orEmpty().forEach(action)
            }
        }
    }

    private fun Station.matches(type: String?): Boolean {
        if (type == null) return true
        return this.type.id.path == type || this.type.id.toString() == type
    }
}
