package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.api.providers.SeasonProvider
import dev.roxandi.manimals.core.scheduler.nearby
import dev.roxandi.manimals.core.time.dayTime
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.behavior.Call
import org.bukkit.GameMode
import org.bukkit.attribute.Attribute
import org.bukkit.block.BlockFace
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import java.util.UUID

// TODO(Q-112): the ticks of a day that count as night.
private val NIGHT = 13_000L until 23_000L

/** A living entity near an animal, as it was when the snapshot was taken. */
internal class Neighbor(
    /** The entity type, without `minecraft:`. */
    val type: String,
    val species: CompiledSpecies?,
    val player: Boolean,
    val distance: Double,
    /** The tags of a vanilla entity (`behavior.vanilla_tags`); an animal has the tags of its species. */
    val vanillaTags: Set<String> = emptySet(),
    val observer: CompiledSpecies? = null,
) {
    /** `player`, `#tag`, a species id or an entity type id. */
    fun matches(target: String): Boolean {
        if (target.startsWith("#")) return taggedRelative(target)
        val id = target.removePrefix("minecraft:")
        return type == id || (player && id == "player") || species?.id?.toString() == target || species?.id?.path == id
    }

    private fun taggedRelative(target: String): Boolean =
        when {
            target == "#prey" -> species?.id in observer?.predatorOf.orEmpty()
            target == "#predator" && observer?.id in species?.predatorOf.orEmpty() -> true
            else -> target.substring(1) in (species?.tags ?: vanillaTags)
        }

    fun tagged(tag: String): Boolean = matches("#${tag.removePrefix("#")}") || matches(tag)
}

/** The owner of an animal and how much it trusts them (R-TAME-06). */
public class Bond(
    public val owner: UUID,
    public val trust: Double,
)

/** What an animal sees of the world, taken on its thread and read by the decision on another one. */
internal class WorldSnapshot(
    val world: UUID,
    val position: Vector,
    /** The time of the day, 0 until 24000. */
    val time: Long,
    /** `clear`, `rain` or `thunder`. */
    val weather: String,
    val biome: String,
    val blockBelow: String,
    val light: Int,
    val sheltered: Boolean,
    val inWater: Boolean,
    val ridden: Boolean,
    /** The share of the maximum health. */
    val health: Double,
    val neighbors: List<Neighbor>,
    /** The items held by the players around, as `provider:id` references (`holding`). */
    val held: Set<String> = emptySet(),
    /** The season of the world now, one of `Seasons.ALL`; null without a `SeasonProvider` (R-BRG-02). */
    val season: String? = null,
    /** The temperature where the animal is, or null without a `SeasonProvider`. */
    val temperature: Double? = null,
    /** The owner when they are online, else null. */
    val owner: UUID? = null,
    /** How far the owner is, or null when they are offline or in another world. */
    val ownerDistance: Double? = null,
    /** The trust in the owner, 0 for a wild animal. */
    val trust: Double = 0.0,
    /** The regions that cover the animal (`region()`); empty without a protection bridge (R-BRG-04). */
    val regions: Set<String> = emptySet(),
    /** The flags of [ProtectionFlags] that do not allow what they guard where the animal is (`region_flag()`). */
    val deniedFlags: Set<String> = emptySet(),
) {
    val night: Boolean get() = time in NIGHT
}

internal class WorldSnapshotCollector(
    private val vanillaTags: (String) -> Set<String> = { emptySet() },
    private val speciesOf: (Entity) -> CompiledSpecies?,
    /** The `provider:id` of an item, or null when no provider claims it. */
    private val itemRef: (ItemStack) -> String? = { null },
    /** The season of a world and its temperature; without a `SeasonProvider` there is none (R-BRG-02). */
    private val seasons: () -> SeasonProvider? = { null },
    /** The owner and the trust of an animal; null for a wild one. */
    private val bond: (Entity) -> Bond? = { null },
    /** What the regions allow; null without a protection bridge (R-BRG-04). */
    private val protection: () -> ProtectionProvider? = { null },
) {
    /** Call it on the thread of [body]; entities further than [radius] are not looked for. */
    fun collect(
        body: Mob,
        radius: Double,
    ): WorldSnapshot {
        val location = body.location
        val world = location.world
        val block = location.block
        val max = body.getAttribute(Attribute.MAX_HEALTH)?.value ?: body.health
        val seen = nearby(body, radius)
        val season = seasons()
        val bonded = bond(body)
        val guard = protection()
        val owner = bonded?.let { body.server.getPlayer(it.owner) }
        return WorldSnapshot(
            world = world.uid,
            position = location.toVector(),
            time = dayTime(world),
            weather =
                when {
                    world.isThundering -> "thunder"
                    world.hasStorm() -> "rain"
                    else -> "clear"
                },
            biome = block.biome.key.key,
            blockBelow =
                block
                    .getRelative(BlockFace.DOWN)
                    .type.key.key,
            light = block.lightLevel.toInt(),
            sheltered = world.getHighestBlockYAt(location.blockX, location.blockZ) > location.blockY,
            inWater = body.isInWater,
            ridden = body.passengers.any { it is LivingEntity },
            health = if (max > 0) body.health / max else 0.0,
            neighbors = seen.neighbors,
            held = seen.held,
            season = season?.season(world)?.lowercase(),
            temperature = season?.temperature(world, location),
            owner = bonded?.owner?.takeIf { owner != null },
            ownerDistance = owner?.let { body.ownerTarget(it, guard) }?.at?.distance(location),
            trust = bonded?.trust ?: 0.0,
            regions = guard?.regions(location).orEmpty(),
            deniedFlags =
                guard
                    ?.let { g ->
                        ProtectionFlags.ALL.filterNotTo(hashSetOf()) { g.allowed(it, location) }
                    }.orEmpty(),
        )
    }

    private class Nearby(
        val neighbors: List<Neighbor>,
        val held: Set<String>,
    )

    private fun nearby(
        body: Mob,
        radius: Double,
    ): Nearby {
        if (radius <= 0) return Nearby(emptyList(), emptySet())
        val here = body.location
        val neighbors = ArrayList<Neighbor>()
        val observer = speciesOf(body)
        val held = HashSet<String>()
        body.nearby(radius).forEach {
            if (it !is LivingEntity || !it.local()) return@forEach
            val distance = it.location.distance(here)
            if (distance > radius) return@forEach
            val passerby = it is Player && it.isOnline && !it.isDead && it.gameMode != GameMode.SPECTATOR
            neighbors +=
                Neighbor(it.type.key.key, speciesOf(it), passerby, distance, vanillaTags(it.type.key.key), observer)
            if (it is Player) {
                held += listOfNotNull(itemRef(it.inventory.itemInMainHand), itemRef(it.inventory.itemInOffHand))
            }
        }
        return Nearby(neighbors, held)
    }
}

/**
 * The events of the world between two snapshots, of those the behavior listens to ([subscribed]). [near] holds the
 * `sense` and `player_near` calls that saw something last time and is updated.
 */
@Suppress("CyclomaticComplexMethod")
internal fun worldEvents(
    previous: WorldSnapshot?,
    current: WorldSnapshot,
    subscribed: List<Call>,
    near: MutableSet<Map<String, Any>>,
    lowHealth: Double,
): List<BehaviorEvent> {
    val events = ArrayList<BehaviorEvent>()
    subscribed.forEach { call ->
        val radius = (call.args["r"] as? Number)?.toDouble() ?: return@forEach
        val seen =
            when (call.name) {
                "player_near" -> {
                    current.neighbors.any { it.player && it.distance <= radius }
                }

                "player_group" -> {
                    current.neighbors.count { it.player && it.distance <= radius } >= 2
                }

                "sense" -> {
                    val tag = call.args["tag"] as String
                    current.neighbors.any { it.distance <= radius && it.tagged(tag) }
                }

                else -> {
                    return@forEach
                }
            }
        // Raised when something comes near, not while it stays; one event serves every equal call.
        val key = call.args + ("event" to call.name)
        if (!seen) {
            near -= key
        } else if (near.add(key)) {
            events += BehaviorEvent(call.name, call.args)
        }
    }
    if (previous == null) return events
    if (previous.night != current.night) events += BehaviorEvent(if (current.night) "night" else "day")
    if (previous.season != current.season && current.season != null) {
        events +=
            BehaviorEvent(
                "season_change",
                mapOf("from" to (previous.season ?: ""), "to" to current.season),
            )
    }
    if (previous.weather != current.weather) {
        events += BehaviorEvent("weather_change")
        // TODO(Q-112): `thunder` is the start of a thunderstorm, `sound{type=thunder}` a strike that is heard.
        if (current.weather == "thunder") events += BehaviorEvent("thunder")
    }
    if (previous.health > lowHealth && current.health <= lowHealth) events += BehaviorEvent("low_health")
    return events
}
