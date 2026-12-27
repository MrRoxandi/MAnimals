package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.HomeAnchor
import dev.roxandi.manimals.api.Homes
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.modules.ownership.domain.OwnershipState
import org.bukkit.Location
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val CENTER = 0.5

@Suppress("ReturnCount")
internal class PetHomes(
    private val services: MAnimals,
    private val plugin: Plugin,
) : Homes {
    private val checking = ConcurrentHashMap.newKeySet<UUID>()
    private val control get() = services.control()

    override fun set(
        animal: UUID,
        player: Player,
        region: String?,
    ): Boolean {
        if (region != null && region.isBlank()) return false
        val at = player.location
        val home = HomeAnchor(animal, player.uniqueId, at.world.uid, at.blockX, at.blockY, at.blockZ, region)
        return check(animal, player, home) { live, state ->
            control.writeData(live, OwnershipData, state.copy(home = home))
        }
    }

    override fun clear(
        animal: UUID,
        player: Player,
    ): Boolean =
        check(animal, player, null) { live, state ->
            state.home != null && control.writeData(live, OwnershipData, state.copy(home = null))
        }

    override fun destination(
        animal: UUID,
        actor: UUID,
    ): HomeAnchor? {
        val player = plugin.server.getPlayer(actor) ?: return null
        val live = services.animals().loaded(animal) ?: return null
        val home = state(live)?.home ?: return null
        return home.takeIf { check(animal, player, home) { _, data -> data.home == home } }
    }

    private fun state(live: Animal): OwnershipState? =
        try {
            control.readData(live, OwnershipData) ?: OwnershipState()
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun check(
        id: UUID,
        player: Player,
        home: HomeAnchor?,
        commit: (Animal, OwnershipState) -> Boolean,
    ): Boolean {
        if (!checking.add(id)) return false
        try {
            val live = services.animals().loaded(id) ?: return false
            val body = control.body(live) ?: return false
            val profile = live.profile
            val actor = services.identities()?.session(player.uniqueId)
            val revision = revision(player, id) ?: return false
            if (!allowed(live, player, body)) return false
            val here = player.location
            val source = body.location

            fun current() =
                live.profile === profile && allowed(live, player, body) && revision(player, id) == revision &&
                    here == player.location && source == body.location && actor?.allows(id) != false
            if (!permitted(live, player, body, home, ::current)) return false
            return commit(live, state(live) ?: return false)
        } finally {
            checking.remove(id)
        }
    }

    private fun revision(
        player: Player,
        id: UUID,
    ): Long? =
        (services.ownership()?.ownedState(player.uniqueId) as? OwnerRead.Ready)
            ?.list
            ?.find { it.entry.id == id && it.status == OwnerStatus.ACTIVE }
            ?.revision

    private fun allowed(
        live: Animal,
        player: Player,
        body: Mob,
    ): Boolean {
        val actor = player.uniqueId
        return online(player, body) &&
            live.profile.id != "legacy" && live.profile.allows("pet") && control.profile(live) === live.profile &&
            services.taming()?.owner(live) == actor &&
            services.ownership()?.can(live, actor, AccessRights.MANAGE) == true &&
            services.companions()?.changing(live.id) != true && control.body(live) === body
    }

    private fun online(
        player: Player,
        body: Mob,
    ): Boolean =
        plugin.server.isOwnedByCurrentRegion(body) && plugin.server.isOwnedByCurrentRegion(player) &&
            player.isOnline && player.isValid && !player.isDead &&
            plugin.server.getPlayer(player.uniqueId) === player &&
            player.hasPermission("manimals.animals") && player.world == body.world && body.isValid && !body.isDead

    private fun permitted(
        live: Animal,
        player: Player,
        body: Mob,
        home: HomeAnchor?,
        current: () -> Boolean,
    ): Boolean {
        val policy = services.profiles() ?: return false
        val guard = services.protection()

        fun enter(at: Location): Boolean =
            policy.permits(live.profile, ProfileAction.ENTER, at) &&
                policy.permits(live.profile, ProfileAction.RECALL, at)
        val source = body.location
        if (!source.available(player) || !enter(source) ||
            guard?.allowed(ProtectionFlags.PET_ENTER, source, player) == false
        ) {
            return false
        }
        if (home == null) return current()
        if (!home.matches(live, player, body)) return false
        val at = Location(body.world, home.x + CENTER, home.y.toDouble(), home.z + CENTER)
        if (!at.available(player) || !region(home, at)) return false
        val species = services.species().get(live.species) ?: return false
        val landing = Landing(body, species, player, guard, ::enter)
        return landing.admitted(at) && current() && landing.clear(at)
    }

    private fun HomeAnchor.matches(
        live: Animal,
        player: Player,
        body: Mob,
    ): Boolean = owner == player.uniqueId && animal == live.id && world == body.world.uid

    private fun region(
        home: HomeAnchor,
        at: Location,
    ): Boolean = home.region == null || services.protection()?.regions(at)?.contains(home.region) == true
}
