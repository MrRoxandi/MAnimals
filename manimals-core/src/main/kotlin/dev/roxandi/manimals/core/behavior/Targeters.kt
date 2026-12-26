package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Homes
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.StationUse
import dev.roxandi.manimals.api.providers.CropProvider
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.core.population.PopulationDirector
import dev.roxandi.manimals.core.scheduler.nearby
import dev.roxandi.manimals.core.scheduler.regionized
import dev.roxandi.manimals.core.stations.Station
import dev.roxandi.manimals.core.stations.Stations
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.util.Vector
import java.util.UUID

// The species tag `@threat` looks for.
private const val PREDATOR = "#predator"

// A block coordinate to the coordinate of its chunk.
private const val CHUNK_SHIFT = 4

/** What a targeter found: a place, and the entity that is there if there is one. */
internal class Target(
    val entity: Entity?,
    val at: Location,
    /** The station when a station targeter found it (R-STN-01). */
    val station: Station? = null,
    val owner: UUID? = null,
    val home: UUID? = null,
    val roost: Boolean = false,
    val anchor: String? = null,
) {
    constructor(entity: Entity) : this(entity, entity.location)
}

internal fun Mob.canTarget(at: Location): Boolean =
    at.x.isFinite() && at.y.isFinite() && at.z.isFinite() && at.world == world &&
        at.y >= world.minHeight && at.y < world.maxHeight && world.worldBorder.isInside(at) &&
        (!regionized || server.isOwnedByCurrentRegion(at)) &&
        world.isChunkLoaded(at.blockX shr CHUNK_SHIFT, at.blockZ shr CHUNK_SHIFT)

private val HAZARDS = setOf(Material.LAVA, Material.FIRE, Material.SOUL_FIRE, Material.POWDER_SNOW)

internal fun Brain.allowsStep(
    at: Location,
    protection: ProtectionProvider?,
): Boolean {
    if (!permits(ProfileAction.ENTER, at.clone())) return false
    return !species.movement.airborne ||
        (permits(ProfileAction.FLIGHT, at.clone()) && protection?.allowed(ProtectionFlags.FLY, at.clone()) != false)
}

@Suppress("ReturnCount")
internal fun Mob.ownerTarget(
    player: Player,
    guard: ProtectionProvider?,
): Target? {
    if (!player.local() || !player.isOnline) return null
    if (!player.isValid || player.isDead) return null
    val at = player.location
    if (!canTarget(at) || guard?.allowed(ProtectionFlags.PET_ENTER, at, player) == false) return null
    val type = at.block.type
    if (type.isSolid || type in HAZARDS) return null
    return Target(player, at, owner = player.uniqueId)
}

/** The targeters of the actions (`@herd{r=8}`). Call them on the thread of the animal. */
@Suppress("TooManyFunctions")
internal class Targeters(
    private val speciesOf: (Entity) -> CompiledSpecies?,
    private val settings: () -> BehaviorSettings,
    private val stations: () -> Stations? = { null },
    /** The plantings of the crop bridge (R-BRG-05); null without the bridge. */
    private val crops: () -> CropProvider? = { null },
    private val protection: () -> ProtectionProvider? = { null },
    private val currentOwner: (Brain) -> UUID? = { it.world?.owner },
    private val herdMember: (Entity) -> Boolean = { true },
    private val homes: () -> Homes? = { null },
    private val extraTags: (String) -> Set<String> = { emptySet() },
) {
    /** The quality of a drink at a water station. */
    val waterQuality: Int get() = stations()?.waterQuality ?: DEFAULT_WATER_QUALITY
    var population: PopulationDirector? = null
    var paths: CarrierPaths? = null

    @Suppress("ReturnCount")
    fun roost(
        brain: Brain,
        name: String?,
    ): Target? {
        val mob = brain.body
        if (regionized || !mob.local()) return null
        val at = population?.landing(brain.animal.id, mob, name) ?: return null
        return if (mob.canTarget(at) && permitted(brain, at)) Target(null, at, roost = true, anchor = name) else null
    }

    fun permitted(
        brain: Brain,
        at: Location,
    ): Boolean = brain.allowsStep(at, protection())

    fun inRange(
        brain: Brain,
        receiver: Brain?,
        args: Map<String, Any>,
    ): Boolean {
        if (!brain.awake || receiver?.awake != true || !receiver.body.isValid) return false
        val at = receiver.body.location
        val radius = radius(args)
        return brain.body.canTarget(at) && brain.body.location.distanceSquared(at) <= radius * radius &&
            population?.neighbor(receiver.animal.id) === receiver.body
    }

    @Suppress("ReturnCount")
    private fun flock(
        brain: Brain,
        radius: Double,
    ): List<Target> {
        val director = population ?: return emptyList()
        val budget = paths ?: return emptyList()
        val id = brain.animal.id
        val mob = brain.body
        if (regionized || !mob.local() || director.neighbor(id) !== mob) return emptyList()
        if (!budget.flocks.take(budget.tick, id)) return emptyList()
        val here = mob.location
        return director
            .flock(id)
            .asSequence()
            .take(MAX_FLOCK_SIZE)
            .filter { it != id }
            .mapNotNull(director::neighbor)
            .filter { it.local() && it.isValid && !it.isDead && it.world == here.world }
            .map(::Target)
            .filter { it.at.distanceSquared(here) <= radius * radius && mob.canTarget(it.at) }
            .filter { permitted(brain, it.at) }
            .sortedBy { it.at.distanceSquared(here) }
            .toList()
    }

    private fun herd(
        brain: Brain,
        radius: Double,
    ): List<Target> {
        if (!settings().herdEnabled || !brain.animal.profile.allows("herd")) return emptyList()
        return around(brain, radius) { speciesOf(it)?.id == brain.species.id && herdMember(it) }.map(::Target)
    }

    /** An empty list when there is nobody. */
    @Suppress("CyclomaticComplexMethod")
    fun find(
        brain: Brain,
        name: String,
        args: Map<String, Any>,
        now: Long,
    ): List<Target> =
        when (name) {
            "self" -> {
                listOf(Target(brain.body))
            }

            "attacker" -> {
                one(brain.attacker, now)
            }

            "leader" -> {
                listOfNotNull(brain.leader?.takeIf { it != brain.body && it.local() && it.isValid }?.let(::Target))
            }

            "prey" -> {
                nearest(brain, radius(args), "#prey")
            }

            "threat" -> {
                one(brain.threat, now).ifEmpty { nearest(brain, settings().herdRadius, PREDATOR) }
            }

            "herd" -> {
                herd(brain, radius(args))
            }

            "flock" -> {
                flock(brain, radius(args))
            }

            "roost" -> {
                listOfNotNull(roost(brain, args["name"] as? String))
            }

            "nearest" -> {
                nearest(brain, radius(args), args["species"] as? String, tag(args["tag"] as? String))
            }

            "players" -> {
                if (args["owner_only"] == true) {
                    listOfNotNull(owner(brain, radius(args)))
                } else {
                    around(brain, radius(args)) { it is Player }.map(::Target)
                }
            }

            "block" -> {
                listOfNotNull(block(brain, args["type"] as? String, args["r"] as? Number)?.let { Target(null, it) })
            }

            "station" -> {
                listOfNotNull(station(brain, args["type"] as? String, null, args["r"] as? Number))
            }

            "home" -> {
                listOfNotNull(home(brain))
            }

            // R-BRG-05: a planting of the crop bridge; a ripe one unless the behavior says otherwise.
            "crop" -> {
                listOfNotNull(crop(brain, radius(args), args["ripe"] as? Boolean))
            }

            "owner" -> {
                listOfNotNull(owner(brain, null))
            }

            "var" -> {
                listOfNotNull(variable(brain, args["name"] as? String))
            }

            // Owner, home, rider, family, stations and crops come with their modules.
            else -> {
                emptyList()
            }
        }

    @Suppress("ReturnCount")
    private fun home(brain: Brain): Target? {
        if (brain.animal.profile.id == "legacy") return station(brain, null, StationUse.HOME, null)
        val owner = currentOwner(brain) ?: return null
        val point = homes()?.destination(brain.animal.id, owner) ?: return null
        val at = Location(brain.body.world, point.x + 0.5, point.y.toDouble(), point.z + 0.5)
        return Target(null, at, home = point.assignment)
    }

    // The owner, when they are online and within [radius] if there is one.
    @Suppress("ReturnCount")
    private fun owner(
        brain: Brain,
        radius: Double?,
    ): Target? {
        val seen = brain.world ?: return null
        val id = seen.owner ?: return null
        if (seen.ownerDistance == null || currentOwner(brain) != id) return null
        val player = brain.body.server.getPlayer(id) ?: return null
        val target = brain.body.ownerTarget(player, protection()) ?: return null
        return target.takeIf { radius == null || it.at.distanceSquared(brain.body.location) <= radius * radius }
    }

    private fun one(
        memory: Memory?,
        now: Long,
    ): List<Target> =
        listOfNotNull(
            memory
                ?.takeIf {
                    it.until >= now && it.entity.local() && it.entity.isValid
                }?.let { Target(it.entity) },
        )

    private fun radius(args: Map<String, Any>): Double =
        ((args["r"] as? Number)?.toDouble() ?: settings().herdRadius).coerceAtMost(settings().maxRadius)

    private fun tag(tag: String?): String? = tag?.let { "#${it.removePrefix("#")}" }

    // The closest first.
    private fun around(
        brain: Brain,
        radius: Double,
        wanted: (Entity) -> Boolean,
    ): List<Entity> {
        val here = brain.body.location
        return brain.body
            .nearby(radius)
            .filter { it is LivingEntity && it.local() && wanted(it) }
            .map { it to it.location.distanceSquared(here) }
            .filter { it.second <= radius * radius }
            .sortedBy { it.second }
            .map { it.first }
    }

    private fun nearest(
        brain: Brain,
        radius: Double,
        vararg wanted: String?,
    ): List<Target> {
        val targets = wanted.filterNotNull()
        val found =
            around(brain, radius.coerceAtMost(settings().maxRadius)) { entity ->
                val type = entity.type.key.key
                val tags = settings().vanillaTags[type].orEmpty() + extraTags(type)
                val seen = Neighbor(type, speciesOf(entity), entity is Player, 0.0, tags, brain.species)
                targets.all(seen::matches)
            }
        return listOfNotNull(found.firstOrNull()?.let(::Target))
    }

    // ponytail: looks at every block of the cube; behavior.block_radius keeps it small.
    fun block(
        brain: Brain,
        type: String?,
        radius: Number?,
    ): Location? = block(brain, listOfNotNull(type), radius, 0)

    /** The closest block of [types]; [below] looks for the ground an animal can stand on, one block lower. */
    fun block(
        brain: Brain,
        types: List<String>,
        radius: Number?,
        below: Int,
    ): Location? {
        val wanted = types.map { it.removePrefix("minecraft:") }.toSet()
        if (wanted.isEmpty()) return null
        val limit = settings().blockRadius
        val reach = (radius?.toInt() ?: limit).coerceIn(0, limit)
        val here = brain.body.location
        val world = here.world
        var best: Location? = null
        var distance = Double.MAX_VALUE
        for (x in -reach..reach) {
            // Nothing is above or below the world.
            val lowest = (here.blockY - below - reach).coerceAtLeast(world.minHeight)
            val highest = (here.blockY - below + reach).coerceAtMost(world.maxHeight - 1)
            for (y in lowest..highest) {
                for (z in -reach..reach) {
                    // Reading a block of an unloaded chunk would load it on the tick; an animal cannot eat there.
                    val bx = here.blockX + x
                    val bz = here.blockZ + z
                    val cx = bx shr CHUNK_SHIFT
                    val cz = bz shr CHUNK_SHIFT
                    val loaded =
                        (!regionized || brain.body.server.isOwnedByCurrentRegion(world, cx, cz)) &&
                            world.isChunkLoaded(cx, cz)
                    val block = if (loaded) world.getBlockAt(bx, y, bz) else null
                    if (block == null || block.type.key.key !in wanted) continue
                    // The center of the block, lifted by [below] to the place an animal stands on it.
                    val at = Location(world, block.x + HALF, block.y + below.toDouble(), block.z + HALF)
                    val found = at.distanceSquared(here)
                    if (found < distance) {
                        best = at
                        distance = found
                    }
                }
            }
        }
        return best
    }

    // R-STN-01: the nearest station of [type] (a path or a full id) within [radius], from the index of the chunks.
    fun station(
        brain: Brain,
        type: String?,
        use: StationUse?,
        radius: Number?,
    ): Target? {
        val index = stations()?.takeIf { brain.animal.profile.allows("stations") } ?: return null
        val reach = (radius?.toDouble() ?: index.searchRadius).coerceAtMost(settings().maxRadius)
        return index.nearest(brain.body.location, reach, type, use)?.let { Target(null, it.at, it) }
    }

    // R-BRG-05: the nearest planting of the bridge within [radius], a ripe one unless `ripe` says otherwise. The
    // bridge reads the data of its plugin, so no block of the world is looked at here.
    fun crop(
        brain: Brain,
        radius: Double,
        ripe: Boolean?,
    ): Target? {
        val provider = crops() ?: return null
        val wanted = ripe ?: true
        val here = brain.body.location
        return provider
            .cropsAround(here, radius)
            .filter { it.ripe == wanted }
            .map { it to it.block.location.distanceSquared(here) }
            .filter { it.second <= radius * radius }
            .minByOrNull { it.second }
            ?.first
            ?.block
            ?.location
            ?.clone()
            ?.add(HALF, 0.0, HALF)
            ?.let { Target(null, it) }
    }

    // `x,y,z`, `world,x,y,z` or the id of an entity.
    @Suppress("ReturnCount")
    private fun variable(
        brain: Brain,
        name: String?,
    ): Target? {
        val text = name?.let { brain.variable(it) } as? String ?: return null
        val parts = text.split(',').map(String::trim)
        if (parts.size == 1) {
            val id = runCatching { UUID.fromString(text) }.getOrNull() ?: return null
            return brain.body.server
                .getEntity(id)
                ?.takeIf { it.local() }
                ?.let(::Target)
        }
        val numbers = parts.takeLast(AXES).mapNotNull(String::toDoubleOrNull)
        if (numbers.size != AXES || parts.size > AXES + 1) return null
        val world =
            if (parts.size == AXES) brain.body.world else brain.body.server.getWorld(parts.first()) ?: return null
        return Target(null, Vector(numbers[0], numbers[1], numbers[2]).toLocation(world))
    }

    private companion object {
        private const val AXES = 3
        private const val HALF = 0.5

        // A station of a content that does not say better (R-STN-01).
        private const val DEFAULT_WATER_QUALITY = 3
    }
}
