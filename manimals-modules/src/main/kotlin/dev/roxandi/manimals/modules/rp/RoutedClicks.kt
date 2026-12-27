package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalInteractionEvent
import dev.roxandi.manimals.api.InteractionDefinition
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.api.providers.ProtectionFlags
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private typealias Apply = (Animal, Player, ItemStack, String, InteractionDefinition) -> Boolean

/** An explicit route owns the click, including denial. Never fall through to feeding or another tool. */
@Suppress("ReturnCount")
internal class RoutedClicks(
    private val services: MAnimals,
    private val ref: (ItemStack) -> ItemRef?,
) {
    private val pending = ConcurrentHashMap.newKeySet<UUID>()

    @Volatile var definitions: List<InteractionDefinition> = emptyList()

    fun dispatch(
        event: PlayerInteractEntityEvent,
        hit: (Animal, Vector) -> String?,
        apply: Apply,
    ): Boolean {
        if (definitions.isEmpty() || event.hand != EquipmentSlot.HAND) return false
        val animal = services.animals().get(event.rightClicked) ?: return false
        val player = event.player
        val actor = services.identities()?.session(player.uniqueId)
        val route = match(animal, player) ?: return false
        // Bukkit sends a targeted packet before the ordinary click. Handle only the appropriate one.
        if (event is PlayerInteractAtEntityEvent && route.zone == null) return true
        event.isCancelled = true
        if (event !is PlayerInteractAtEntityEvent && route.zone != null) return true
        if (!pending.add(animal.id)) return true
        try {
            val zone = zone(event, animal, route, hit)
            val failure =
                when {
                    zone == null -> "rp.zone"
                    !Request(event.rightClicked, player, animal, route, actor).admit(zone) -> "rp.denied"
                    !apply(animal, player, player.inventory.itemInMainHand, zone, route) -> "rp.unavailable"
                    else -> return true
                }
            val text = services.texts().line(failure, player, emptyMap())
            player.sendMessage(MiniMessage.miniMessage().deserialize(text))
        } finally {
            pending.remove(animal.id)
        }
        return true
    }

    private fun zone(
        event: PlayerInteractEntityEvent,
        animal: Animal,
        route: InteractionDefinition,
        hit: (Animal, Vector) -> String?,
    ): String? {
        if (event !is PlayerInteractAtEntityEvent) return "body"
        val point =
            event.rightClicked.location
                .toVector()
                .add(event.clickedPosition)
        return hit(animal, point)?.takeIf { it == route.zone }
    }

    private fun match(
        animal: Animal,
        player: Player,
    ): InteractionDefinition? {
        if (!animal.profile.allows("rp-interactions")) return null
        val held = player.inventory.itemInMainHand
        // Sealed paper, including stale copies, must go through passport validation.
        val paper = held.type == Material.PAPER && player.isSneaking && animal.profile.allows("rp-documents")
        if (paper && held.itemMeta.persistentDataContainer.has(PassportData.seal)) return null
        val item = ref(held) ?: return null
        return definitions.firstOrNull {
            it.profile == animal.profile.id && it.item == item && it.gesture == gesture(player)
        }
    }

    fun allowsDefault(
        body: Entity,
        player: Player,
        animal: Animal,
    ): Boolean =
        if (animal.profile.id == "legacy") {
            services.ownership()?.can(animal, player.uniqueId, AccessRights.MANAGE) == true
        } else {
            Request(body, player, animal, null).admit()
        }

    private inner class Request(
        private val body: Entity,
        private val player: Player,
        private val animal: Animal,
        private val route: InteractionDefinition?,
        private val actor: ActorSession? = services.identities()?.session(player.uniqueId),
    ) {
        private val profile = animal.profile
        private val owner = services.taming()?.owner(animal)
        private val at = body.location
        private val here = player.location
        private val item = player.inventory.itemInMainHand.clone()
        private val right = if (route?.action == "feed") AccessRights.FEED else AccessRights.MANAGE
        private val version = revision()

        private fun revision(): Long? {
            val state = owner?.let { services.ownership()?.ownedState(it) } as? OwnerRead.Ready
            return state?.list?.find { it.entry.id == animal.id && it.status == OwnerStatus.ACTIVE }?.revision
        }

        private fun current(): Boolean =
            body.isValid && !body.isDead && at == body.location && services.control().body(animal) === body &&
                services.control().profile(animal) === profile &&
                services.companions()?.changing(animal.id) != true &&
                services.taming()?.owner(animal) == owner &&
                (owner == null || (version != null && revision() == version))

        private fun acting(): Boolean =
            player.isOnline && player.isValid && !player.isDead &&
                player.server.getPlayer(player.uniqueId) === player &&
                here == player.location && player.world == body.world && item == player.inventory.itemInMainHand &&
                (route?.gesture ?: "sneak") == gesture(player) && route?.permission?.let(player::hasPermission) != false

        private fun matches(): Boolean =
            if (route == null) {
                definitions.none { it.profile == profile.id }
            } else {
                match(animal, player) === route
            }

        private fun allowed() =
            services.profiles()?.permits(profile, ProfileAction.ENTER, at) != false &&
                services.protection()?.allowed(ProtectionFlags.PET_ENTER, at, player) != false &&
                services.ownership()?.can(animal, player.uniqueId, right) == true &&
                matches() && current() && acting() && actor?.current() != false

        fun admit(zone: String = "body"): Boolean {
            if (!current() || !acting() || !allowed()) return false
            if (route == null) return true
            return AnimalInteractionEvent(animal, player.uniqueId, route, zone).callEvent() && allowed()
        }
    }

    private fun gesture(player: Player) = if (player.isSneaking) "sneak" else "click"
}
