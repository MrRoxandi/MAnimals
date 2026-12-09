package dev.roxandi.manimals.core.products

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.ProductSpec
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.stations.Stations
import dev.roxandi.manimals.engine.random.SeededRandom
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

// The stream of the seed of an animal that the amount of a product is rolled from.
private const val PRODUCT_STREAM = 3L

private const val QUALITY = "quality"

/**
 * Gives a product (R-PRD-03, R-PRD-04): builds the items of its provider, writes the data of the animal into them and
 * hands them to a player or puts them down at the station or at the animal. The quality is written as a number at
 * `manimals:quality`, where the feeding reads it; every other key is a text at `manimals:<key>`.
 */
internal class ProductDelivery(
    private val animals: AnimalBinder,
    private val items: ItemProviders,
    private val stations: Stations,
    private val log: (String) -> Unit,
) {
    /** The name of the farm of [animal] (R-PRD-04): the world it lives in until animals have owners (TODO(Q-245)). */
    fun farm(animal: Animal): String =
        animals
            .bodyOf(animal)
            ?.world
            ?.name
            .orEmpty()

    fun produce(
        animal: Animal,
        product: ProductSpec,
        data: Map<String, String>,
        player: Player?,
    ) {
        val body = animals.bodyOf(animal) ?: return
        val random = SeededRandom(animal.seed()).stream(PRODUCT_STREAM + body.ticksLived)
        val span = product.amount.last - product.amount.first
        val amount = product.amount.first + if (span > 0) random.nextInt(span + 1) else 0
        val stack = items.item(product.item, amount)
        if (stack == null) {
            log("MAnimals: the product ${product.id} names the item ${product.item}, which no provider gives")
            return
        }
        stack.editMeta { meta -> data.forEach { (key, value) -> write(meta.persistentDataContainer, key, value) } }
        if (player != null) {
            take(player, product)
            player.inventory
                .addItem(stack)
                .values
                .forEach { player.world.dropItem(player.location, it) }
        } else {
            val at = place(product, body.location)
            at.world.dropItem(at, stack)
        }
    }

    // A timer product lands at the closest station of its type, and at the animal when there is none (R-STN-01).
    private fun place(
        product: ProductSpec,
        animal: Location,
    ): Location {
        val station = product.station?.let { stations.nearest(animal, stations.searchRadius, type = it) }
        return station?.at?.clone()?.add(HALF, 1.0, HALF) ?: animal
    }

    private fun take(
        player: Player,
        product: ProductSpec,
    ) {
        if (!product.consumeTool || player.gameMode == GameMode.CREATIVE) return
        val hand = player.inventory.itemInMainHand
        hand.amount -= 1
        if (hand.amount <= 0) player.inventory.setItemInMainHand(ItemStack(Material.AIR))
    }

    private fun write(
        container: org.bukkit.persistence.PersistentDataContainer,
        key: String,
        value: String,
    ) {
        val at = NamespacedKey("manimals", key)
        val number = if (key == QUALITY) value.toIntOrNull() else null
        if (number != null) {
            container.set(at, PersistentDataType.INTEGER, number)
        } else {
            container.set(at, PersistentDataType.STRING, value)
        }
    }

    private fun Animal.seed(): Long = id.leastSignificantBits

    private companion object {
        const val HALF = 0.5
    }
}
