package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalRecallEvent
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerRecord
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.modules.ownership.domain.OwnershipRules
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.floor

/** Both entities and the landing must belong to this thread for the entire operation. */
@Suppress("ReturnCount")
internal class ManualRecall(
    private val services: MAnimals,
    private val ownership: Ownership,
    private val reads: OwnerReads,
    private val settings: () -> OwnershipRules?,
) {
    private val pending = ConcurrentHashMap.newKeySet<UUID>()
    private val cooldown = ConcurrentHashMap<UUID, Long>()

    fun clear() = cooldown.clear()

    fun moving(id: UUID): Boolean = id in pending

    fun move(
        id: UUID,
        player: Player,
        actor: ActorSession?,
        save: (Mob) -> Unit,
        acceptsRevision: (Long) -> Boolean,
    ): RecallResult {
        if (services.companions()?.changing(id) == true || !pending.add(id)) return RecallResult.BUSY
        try {
            val rules = settings() ?: return RecallResult.UNAVAILABLE
            if (actor?.current() == false) return RecallResult.STALE
            val animal = services.animals().loaded(id) ?: return missing(player, id, actor, acceptsRevision)
            if (animal.id != id) return RecallResult.STALE
            val body = services.control().body(animal) ?: return RecallResult.UNAVAILABLE
            if (!body.server.isOwnedByCurrentRegion(body)) return RecallResult.UNAVAILABLE
            val owner = services.taming()?.owner(animal) ?: return RecallResult.DENIED
            val record = record(owner, id) ?: return RecallResult.UNAVAILABLE
            if (record.status != OwnerStatus.ACTIVE) return RecallResult.UNAVAILABLE
            if (!acceptsRevision(record.revision)) return RecallResult.STALE
            val request = Request(animal, body, player, record, rules, actor)
            val result = request.execute()
            if (result == RecallResult.RECALLED) {
                val now = services.gameTick()
                cooldown.entries.removeIf { it.value <= now }
                cooldown[id] = now + rules.whistleCooldown
                save(body)
            }
            return result
        } finally {
            pending.remove(id)
        }
    }

    private fun record(
        owner: UUID,
        id: UUID,
    ): OwnerRecord? = (reads.state(owner) as? OwnerRead.Ready)?.list?.find { it.entry.id == id }

    private fun missing(
        player: Player,
        id: UUID,
        actor: ActorSession?,
        acceptsRevision: (Long) -> Boolean,
    ): RecallResult {
        val record = record(player.uniqueId, id) ?: return RecallResult.UNAVAILABLE
        if (!acceptsRevision(record.revision)) return RecallResult.STALE
        if (actor?.allows(id) == false) return RecallResult.DENIED
        if (record.status != OwnerStatus.STORED && reads.revision(id, player.uniqueId) == record.revision) {
            reads.detached(id, OwnerStatus.UNKNOWN)
        }
        return RecallResult.UNAVAILABLE
    }

    fun landing(
        player: Player,
        body: Mob,
        animal: Animal,
    ): Location? {
        val here = player.location
        val policy = services.profiles() ?: return null
        val spec = services.species().get(animal.species) ?: return null
        val guard = services.protection()

        fun allowed(at: Location): Boolean =
            policy.permits(animal.profile, ProfileAction.RECALL, at) &&
                policy.permits(animal.profile, ProfileAction.ENTER, at) &&
                policy.permits(animal.profile, ProfileAction.SPAWN, at)
        if (!player.available() || player.isInsideVehicle || !here.available(player)) return null
        if (!allowed(here) || guard?.permits(here, player) == false) return null
        return Landing(body, spec, player, guard, ::allowed).find(here)
    }

    private inner class Request(
        val animal: Animal,
        val body: Mob,
        val player: Player,
        val record: OwnerRecord,
        val rules: OwnershipRules,
        val actor: ActorSession?,
    ) {
        private val owner = record.entry.owner
        private val profile = animal.profile

        fun execute(): RecallResult {
            checkAccess()?.let { return it }
            val source = body.location
            val here = player.location
            checkPlaces(source, here)?.let { return it }
            val spec = services.species().get(animal.species) ?: return RecallResult.UNAVAILABLE
            val landing = Landing(body, spec, player, services.protection(), ::permitted)
            val at = landing.find(here) ?: return landing.failure
            val event = AnimalRecallEvent(animal, owner, player.uniqueId, at.world.uid, at.x, at.y, at.z)
            if (!event.callEvent()) return RecallResult.CANCELLED
            return land(source, here, at, spec)
        }

        private fun land(
            source: Location,
            here: Location,
            at: Location,
            spec: CompiledSpecies,
        ): RecallResult {
            checkAccess()?.let { return it }
            if (source != body.location || here != player.location) return RecallResult.STALE
            checkPlaces(source, here)?.let { return it }
            val checked = Landing(body, spec, player, services.protection(), ::permitted)
            if (!checked.admitted(at)) return checked.failure
            // Landing invokes protection callbacks, which can change the actor or the bond.
            checkAccess()?.let { return it }
            if (source != body.location || here != player.location) return RecallResult.STALE
            if (!checked.clear(at)) return RecallResult.UNSAFE
            // A queued teleport could outlive the bond, the destination or the checked chunk.
            if (!body.teleport(at)) return RecallResult.FAILED
            if (!current() || body.location.toVector() != at.toVector() || body.world != at.world) {
                return RecallResult.STALE
            }
            return RecallResult.RECALLED
        }

        private fun current(): Boolean {
            val live = services.animals().loaded(animal.id) ?: return false
            return reads.revision(animal.id, owner) == record.revision && settings() === rules &&
                live.species == animal.species && live.stage == animal.stage && live.profile === profile &&
                services.control().body(live) === body && services.taming()?.owner(live) == owner
        }

        private fun checkAccess(): RecallResult? {
            if (services.companions()?.changing(animal.id) == true) return RecallResult.BUSY
            if (services.ownerIndex()?.available() != true) return RecallResult.UNAVAILABLE
            if (!body.server.isOwnedByCurrentRegion(player) || !body.server.isOwnedByCurrentRegion(body)) {
                return RecallResult.UNAVAILABLE
            }
            if (!player.available()) return RecallResult.UNAVAILABLE
            if (player.server.getPlayer(player.uniqueId) !== player ||
                actor?.current() == false
            ) {
                return RecallResult.STALE
            }
            if (!body.isValid || body.isDead || !current()) return RecallResult.STALE
            return checkPolicy()
        }

        private fun checkPolicy(): RecallResult? {
            if (!profile.allowRecall || !profile.allows("ownership")) return RecallResult.DENIED
            if (!player.hasPermission("manimals.animals") ||
                !ownership.can(animal, player.uniqueId, AccessRights.MANAGE)
            ) {
                return RecallResult.DENIED
            }
            val trust = services.taming()?.trust(animal) ?: return RecallResult.DENIED
            if (trust !in (profile.whistleTrust ?: rules.whistleTrust)..MAX_TRUST) return RecallResult.LOW_TRUST
            return checkMovement()
        }

        private fun checkMovement(): RecallResult? {
            if (body.world != player.world) return RecallResult.WRONG_WORLD
            if (body.isInsideVehicle || body.passengers.isNotEmpty() || body.isLeashed) return RecallResult.BUSY
            if (player.isInsideVehicle) return RecallResult.BUSY
            if (services.gameTick() < (cooldown[animal.id] ?: Long.MIN_VALUE)) return RecallResult.COOLDOWN
            return null
        }

        private fun permitted(at: Location): Boolean {
            val policy = services.profiles() ?: return true
            return policy.permits(profile, ProfileAction.RECALL, at) &&
                policy.permits(profile, ProfileAction.ENTER, at)
        }

        private fun checkPlaces(
            source: Location,
            here: Location,
        ): RecallResult? {
            if (!source.available(player) || !here.available(player)) return RecallResult.UNSAFE
            if (source.distanceSquared(here) > rules.whistleRange * rules.whistleRange) return RecallResult.OUT_OF_RANGE
            if (services.profiles()?.permits(profile, ProfileAction.RECALL, source) == false ||
                !permitted(here)
            ) {
                return RecallResult.REGION_DENIED
            }
            val guard = services.protection() ?: return null
            if (!guard.allowed(ProtectionFlags.RECALL, source, player) || !guard.permits(here, player)) {
                return RecallResult.REGION_DENIED
            }
            return null
        }
    }
}

private const val MAX_TRUST = 100.0
private const val CHUNK_SHIFT = 4
private const val HALF = 0.5
private const val MAX_SIZE = 16.0

private fun Player.available(): Boolean = isOnline && isValid && !isDead

internal fun Location.available(player: Player): Boolean =
    x.isFinite() && y.isFinite() && z.isFinite() && y >= world.minHeight && y < world.maxHeight &&
        world.worldBorder.isInside(this) &&
        player.server.isOwnedByCurrentRegion(world, blockX shr CHUNK_SHIFT, blockZ shr CHUNK_SHIFT) &&
        world.isChunkLoaded(blockX shr CHUNK_SHIFT, blockZ shr CHUNK_SHIFT)

private fun ProtectionProvider.permits(
    at: Location,
    player: Player,
): Boolean = allowed(ProtectionFlags.RECALL, at, player) && allowed(ProtectionFlags.PET_ENTER, at, player)

/** Four block-centred sites beside the caller. Check every column of the larger of body and carrier. */
@Suppress("ReturnCount")
internal class Landing(
    body: Mob,
    spec: CompiledSpecies,
    private val player: Player,
    private val guard: ProtectionProvider?,
    private val permitted: (Location) -> Boolean,
) {
    private val carrier = spec.body as? BodySpec.Carrier
    private val width = maxOf(body.width, carrier?.width ?: 0.0)
    private val height = maxOf(body.height, carrier?.height ?: 0.0)
    private val aquatic = spec.movement == MovementClass.WATER
    var failure = RecallResult.UNSAFE
        private set

    fun find(here: Location): Location? {
        val step = ceil(width * HALF + 1)
        val center = Location(here.world, floor(here.x) + HALF, floor(here.y), floor(here.z) + HALF)
        return listOf(
            center.clone().add(0.0, 0.0, step),
            center.clone().subtract(0.0, 0.0, step),
            center.clone().add(step, 0.0, 0.0),
            center.clone().subtract(step, 0.0, 0.0),
        ).firstOrNull { admitted(it) && clear(it) }
    }

    private inline fun columns(
        at: Location,
        check: (Location, Int) -> Boolean,
    ): Boolean {
        if (width !in Double.MIN_VALUE..MAX_SIZE || height !in Double.MIN_VALUE..MAX_SIZE) return false
        if (!at.available(player)) return false
        val radius = ceil((width - 1) * HALF).toInt()
        val top = at.blockY + ceil(height).toInt() - 1
        if (at.blockY <= at.world.minHeight || top >= at.world.maxHeight) return false
        return (-radius..radius).all { x ->
            (-radius..radius).all { z -> check(at.clone().add(x.toDouble(), 0.0, z.toDouble()), top) }
        }
    }

    fun admitted(at: Location): Boolean =
        columns(at) { point, top ->
            (point.blockY..top).all { y ->
                point.y = y.toDouble()
                if (!point.available(player)) return false
                if (!permitted(point) || guard?.permits(point, player) == false) {
                    failure = RecallResult.REGION_DENIED
                    return false
                }
                true
            }
        }

    // No callbacks in this pass: the last veto listener can change even the first column.
    fun clear(at: Location): Boolean =
        columns(at) { point, top ->
            if (!point.available(player)) return false
            val world = point.world
            val floor = world.getBlockAt(point.blockX, point.blockY - 1, point.blockZ).type
            val supported = floor.isOccluding && floor.isSolid && floor != Material.MAGMA_BLOCK
            (aquatic || supported) &&
                (point.blockY..top).all { y ->
                    val type = world.getBlockAt(point.blockX, y, point.blockZ).type
                    if (aquatic) type == Material.WATER else type.isAir
                }
        }
}
