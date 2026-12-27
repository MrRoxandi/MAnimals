package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.modules.rp.domain.tail
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Monster
import org.bukkit.entity.Player
import org.bukkit.entity.Wolf
import java.util.UUID

internal class Workers(
    private val services: MAnimals,
    private val nearbyEntities: (Location, Double) -> Collection<Entity>,
) {
    private val control get() = services.control()

    fun pack(animal: Animal): Boolean =
        "bags" in
            services
                .species()
                .get(animal.species)
                ?.cosmeticSlots
                .orEmpty()

    private fun nearby(
        body: Mob,
        radius: Double,
    ): Sequence<Mob> {
        val here = body.location
        return nearbyEntities(here, radius)
            .asSequence()
            .filterIsInstance<Mob>()
            .filter { it != body && body.server.isOwnedByCurrentRegion(it) }
            .filter { it.location.distanceSquared(here) <= radius * radius }
    }

    fun hitch(
        body: Mob,
        player: Player,
        radius: Double,
    ): Entity? {
        val links: Map<Entity, Entity> =
            nearby(body, radius)
                .filter { it.isLeashed }
                .filter { mob ->
                    val animal = services.animals().get(mob) ?: return@filter false
                    pack(animal) && services.ownership()?.can(animal, player.uniqueId, AccessRights.MANAGE) == true
                }.associate { it to it.leashHolder }
        return tail(player, links)
    }

    @Suppress("ReturnCount")
    fun work(
        turn: SimulationTurn,
        rules: RpRules,
    ) {
        val dog = turn.animal
        if (turn.catchUp || turn.lod != Lod.FULL || dog.livedTicks % rules.interval >= turn.elapsed) return
        val watch = control.inState(dog, "activity/watch")
        if (!watch && !control.inState(dog, "activity/gather")) return
        val owner = services.taming()?.owner(dog) ?: return
        val body = control.body(dog) ?: return
        // Other behaviors (including the house cat) use watch for ordinary idle activity.
        if (watch && body !is Wolf) return
        val local = nearby(body, rules.radiusOfWork)
        if (watch) {
            if (local.any { it is Monster }) {
                body.world.playSound(body.location, "entity.wolf.bark", 1f, 1f)
            }
        } else {
            val here = body.location
            local
                .filter { it.location.distanceSquared(here) > rules.spacing * rules.spacing }
                .filter { herdMember(it, owner, here) }
                .forEach { it.pathfinder.moveTo(here, rules.speed) }
        }
    }

    @Suppress("ReturnCount")
    fun herdMember(
        mob: Mob,
        owner: UUID,
        destination: Location = mob.location,
    ): Boolean {
        if (mob.isLeashed || mob.passengers.isNotEmpty() || mob.vehicle != null) return false
        val animal = services.animals().get(mob) ?: return false
        if (services.profiles()?.permits(animal.profile, ProfileAction.ENTER, destination) == false) return false
        val tags =
            services
                .species()
                .get(animal.species)
                ?.tags
                .orEmpty()
        return animal.profile.allows("herd") && "herd" in tags && services.taming()?.owner(animal) == owner
    }
}
