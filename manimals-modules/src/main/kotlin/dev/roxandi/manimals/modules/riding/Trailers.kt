package dev.roxandi.manimals.modules.riding

import org.bukkit.Server
import org.bukkit.entity.Mob
import org.bukkit.entity.minecart.StorageMinecart
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val REACH = 6.0
private const val SLACK = 2.0

internal class Trailers(
    private val server: Server,
) {
    private data class Link(
        val body: UUID,
        val cart: UUID,
        val weight: Double,
    )

    private val links = ConcurrentHashMap<UUID, Link>()

    fun clear() = links.clear()

    fun detach(id: UUID) {
        links.remove(id)
    }

    fun unload(body: UUID) {
        if (links.isNotEmpty()) links.values.removeIf { it.body == body }
    }

    @Synchronized
    fun attach(
        id: UUID,
        body: Mob,
        cart: StorageMinecart,
        weight: Double,
    ): Boolean {
        if (!near(body, cart) || links.any { it.key != id && it.value.cart == cart.uniqueId }) return false
        links[id] = Link(body.uniqueId, cart.uniqueId, weight)
        return true
    }

    private fun near(
        body: Mob,
        cart: StorageMinecart,
    ): Boolean =
        server.isOwnedByCurrentRegion(cart) && cart.world == body.world &&
            body.location.distanceSquared(cart.location) <= REACH * REACH

    fun pull(
        id: UUID,
        body: Mob,
        harness: Boolean,
        speed: Double,
    ): Double {
        val link = links[id] ?: return 0.0
        val cart = server.getEntity(link.cart) as? StorageMinecart
        return if (!harness || cart == null || !near(body, cart)) {
            detach(id)
            0.0
        } else {
            tow(body, cart, speed, link.weight)
        }
    }

    private fun tow(
        body: Mob,
        cart: StorageMinecart,
        speed: Double,
        weight: Double,
    ): Double {
        val delta =
            body.location
                .subtract(cart.location)
                .toVector()
                .setY(0.0)
        val distance = delta.length()
        val tow = (distance - SLACK).coerceIn(0.0, speed)
        if (distance > 0) delta.multiply(tow / distance)
        cart.velocity = delta.setY(cart.velocity.y)
        return cart.inventory.storageContents
            .filterNotNull()
            .sumOf { weight * it.amount / it.maxStackSize }
    }
}
