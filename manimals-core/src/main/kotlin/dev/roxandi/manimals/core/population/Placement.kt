package dev.roxandi.manimals.core.population

import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModelStatus
import dev.roxandi.manimals.api.PopulationAnchor
import dev.roxandi.manimals.api.PopulationReason
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.core.animal.carriesItems
import dev.roxandi.manimals.core.animal.eligibleViewer
import dev.roxandi.manimals.core.animal.hasIndividual
import dev.roxandi.manimals.core.scheduler.nearbyEntities
import dev.roxandi.manimals.core.time.dayTime
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.entity.Tameable
import kotlin.math.ceil
import kotlin.math.floor

private const val HALF = 0.5
private const val NIGHT = 12000
private const val NATIVE_SIZE = 3.0
private const val MAX_SIZE = 8.0
private const val CHUNK_SHIFT = 4

internal fun PopulationAnchor.at(world: World) = Location(world, x + HALF, y.toDouble(), z + HALF)

internal fun Player.near(
    at: Location,
    radius: Double,
) = world == at.world && location.distanceSquared(at) <= radius * radius

internal fun Mob.convertible(): Boolean =
    isValid && !isDead && !hasIndividual && persistentDataContainer.keys.isEmpty() && customName() == null &&
        !isLeashed && !isInsideVehicle && passengers.isEmpty() && (this as? Tameable)?.isTamed != true &&
        noDamageTicks == 0 && !carriesItems()

internal class Placement(
    private val services: MAnimals,
    val area: Habitat,
    val at: Location,
    val anchor: PopulationAnchor,
    val breed: String?,
    val native: Mob?,
) {
    private val viewers get() = at.world.players.filter { it.near(at, area.viewerRadius) }

    @Suppress("ReturnCount")
    fun check(placed: Entity? = null): PopulationReason {
        if (!weather()) return PopulationReason.CONDITIONS
        if (!at.isChunkLoaded) return PopulationReason.UNLOADED
        if (!allowed()) return PopulationReason.DENIED
        val players = viewers
        if (players.isEmpty()) return PopulationReason.NO_VIEWER
        if (players.any { it.near(at, area.limits.minimum.toDouble()) }) return PopulationReason.TOO_CLOSE
        val status = presentation(players)
        if (status != PopulationReason.READY) return status
        if (placed == null && !convertible()) return PopulationReason.PROTECTED
        return surface(placed ?: native)
    }

    private fun convertible() = native == null || (native.convertible() && native.location == at)

    private fun allowed(): Boolean {
        val policies = services.profiles() ?: return false
        val flags = listOf(ProfileAction.SPAWN, ProfileAction.ENTER, ProfileAction.VISIBILITY)
        return services.protection()?.allowed(ProtectionFlags.WILD_SPAWN, at.clone()) != false &&
            flags.all { policies.permits(area.profile, it, at) }
    }

    private fun weather(): Boolean {
        val day = dayTime(at.world) < NIGHT
        val rain = at.world.hasStorm()
        return (if (day) "night" else "day") !in area.conditions &&
            (if (rain) "!rain" else "rain") !in area.conditions
    }

    private fun presentation(players: List<Player>): PopulationReason {
        var result = PopulationReason.VIEWER_UNCONFIRMED
        for (player in players) {
            if (!player.eligibleViewer()) continue
            val status = services.modelReadiness()?.check(area.species.id, breed, player.uniqueId)
            result =
                when (status) {
                    ModelStatus.READY, ModelStatus.VANILLA -> return PopulationReason.READY
                    ModelStatus.BACKEND_UNAVAILABLE, null -> PopulationReason.BACKEND_UNAVAILABLE
                    ModelStatus.MISSING_MODEL, ModelStatus.MISSING_TEXTURES -> PopulationReason.MISSING_MODEL
                    else -> PopulationReason.VIEWER_UNCONFIRMED
                }
        }
        return result
    }

    @Suppress("ReturnCount")
    fun surface(exclude: Entity? = native): PopulationReason {
        val world = at.world
        val carrier = area.species.body as? BodySpec.Carrier
        val size = carrier?.width ?: NATIVE_SIZE
        val height = carrier?.height ?: NATIVE_SIZE
        if (size > MAX_SIZE || height > MAX_SIZE || !inside(height)) return PopulationReason.UNSAFE
        val radius = size * HALF
        for (x in footprint(at.x, radius)) {
            for (z in footprint(at.z, radius)) {
                if (!world.isChunkLoaded(x shr CHUNK_SHIFT, z shr CHUNK_SHIFT)) return PopulationReason.UNLOADED
                if (!clear(x, z, ceil(at.y + height).toInt())) return PopulationReason.UNSAFE
            }
        }
        val biomes = area.biomes
        if (biomes.isNotEmpty() && at.block.biome.key
                .toString() !in biomes
        ) {
            return PopulationReason.CONDITIONS
        }
        val blocked = nearbyEntities(at, maxOf(radius, height)).any { it !== exclude && it is LivingEntity }
        return if (blocked) PopulationReason.UNSAFE else PopulationReason.READY
    }

    private fun inside(height: Double) =
        at.blockY > at.world.minHeight && at.y + height <= at.world.maxHeight && at.world.worldBorder.isInside(at)

    private fun footprint(
        center: Double,
        radius: Double,
    ) = floor(center - radius).toInt() until ceil(center + radius).toInt()

    private fun clear(
        x: Int,
        z: Int,
        top: Int,
    ): Boolean {
        val world = at.world
        return world.getBlockAt(x, at.blockY - 1, z).type in area.surfaces &&
            (at.blockY until top).all { y -> world.getBlockAt(x, y, z).type.isAir }
    }
}
