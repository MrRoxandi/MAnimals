package dev.roxandi.manimals.core.feeding

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.core.content.Tags
import dev.roxandi.manimals.engine.feeding.FoodQuality
import dev.roxandi.manimals.engine.feeding.Ration
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

private val HUNGER = NamespacedId.of("hunger")

private val THIRST = NamespacedId.of("thirst")

private const val FULL_SATISFACTION = 100.0

/** The quality of a product, written on the item by the products module (R-PRD-03); 1…5. */
public val QUALITY_KEY: NamespacedKey = checkNotNull(NamespacedKey.fromString("manimals:quality"))

/** One mouthful: the item (or block) eaten, its quality and whether it is the favourite food (R-PRD-01, R-PRD-02). */
public data class Food(
    /** A `provider:id` reference, or the block id of grass. */
    public val item: String,
    public val quality: Int,
    public val favorite: Boolean,
)

/**
 * What an animal eats and what a mouthful gives (R-PRD-01, R-PRD-02). A ration is a set of `tags/diet.yml` names, so
 * the tables of items live in the content and are shared with `holding`; the favourite food is an item or a ration.
 */
public class Feeding(
    private val animals: Animals,
    private val species: Species,
    private val items: () -> ItemProviders,
    private val tags: () -> Tags,
    private val settings: () -> FeedingSettings,
    private val control: () -> AnimalControl,
    /** R-LIFE-03: what a mouthful does to the growth of the animal; null when feeding does not shorten it. */
    private val grown: (Animal, Food) -> Unit = { _, _ -> },
    private val remembered: (Animal, UUID) -> Unit = { _, _ -> },
    private val treated: (Animal, UUID) -> Unit = { _, _ -> },
) {
    internal var onHandFeed: (Animal, UUID) -> Unit = { _, _ -> }

    /** The food [stack] is for [species], or null when it is not in its diet. */
    @Suppress("ReturnCount")
    public fun food(
        species: CompiledSpecies,
        stack: ItemStack,
    ): Food? {
        val ration = rationOf(species) ?: return null
        val item = items().refOf(stack)?.toString() ?: return null
        if (!Ration.matches(ration.diet, tags().diet, item)) return null
        val quality =
            stack.itemMeta?.persistentDataContainer?.get(QUALITY_KEY, PersistentDataType.INTEGER)
                ?: settings().itemQuality
        return Food(item, quality, Ration.favorite(ration.favorite, tags().diet, item))
    }

    /** The mouthful of [block] (a block id such as `minecraft:grass_block`), or null when [species] eats nothing. */
    public fun grass(
        species: CompiledSpecies,
        block: String,
    ): Food? {
        val ration = rationOf(species) ?: return null
        return Food(block, settings().grassQuality, Ration.favorite(ration.favorite, tags().diet, block))
    }

    /** Feeds [stack] to [entity]; false when the animal is not one or the item is not its food. */
    @Suppress("ReturnCount")
    public fun feed(
        entity: Entity,
        stack: ItemStack,
        player: UUID? = null,
    ): Boolean {
        val animal = animals.get(entity) ?: return false
        val spec = species.get(animal.species) ?: return false
        val food = food(spec, stack) ?: return false
        if (!feed(animal, food)) return false
        if (player != null) {
            if (animal.profile.allows("taming")) {
                onHandFeed(animal, player)
                if (food.favorite) treated(animal, player)
            }
            if (animal.profile.allows("rp-memory")) remembered(animal, player)
        }
        return true
    }

    /** Gives [animal] the satisfaction and the weight of [food] and tells its behavior with `fed` (R-PRD-02). */
    public fun feed(
        animal: Animal,
        food: Food,
    ): Boolean {
        if (!control().allows(animal, "feeding")) return false
        val needs = control().needs(animal)
        val current = needs[HUNGER] ?: FULL_SATISFACTION
        val satiety = FoodQuality.satiety(food.quality, settings().satiety)
        control().setNeeds(animal, mapOf(HUNGER to (current + satiety).coerceAtMost(FULL_SATISFACTION)))
        val gain = FoodQuality.weight(food.quality, settings().weight)
        control().setWeight(animal, (control().weight(animal) + gain).coerceAtMost(1.0))
        control().emit(
            animal,
            "fed",
            mapOf("item" to food.item, "quality" to food.quality, "favorite" to food.favorite),
        )
        grown(animal, food)
        return true
    }

    private fun rationOf(species: CompiledSpecies) = species.needs[HUNGER]?.takeIf { it.diet.isNotEmpty() }

    /**
     * R-STN-02: [animal] drinks [quality] water and its thirst rises; false when its species has no thirst need. The
     * behavior gets `drank{quality}`.
     */
    public fun drink(
        animal: Animal,
        species: CompiledSpecies,
        quality: Int,
    ): Boolean {
        if (species.needs[THIRST] == null || !control().allows(animal, "feeding")) return false
        val needs = control().needs(animal)
        val current = needs[THIRST] ?: FULL_SATISFACTION
        val amount = FoodQuality.satiety(quality, settings().satiety)
        control().setNeeds(animal, needs + (THIRST to (current + amount).coerceAtMost(FULL_SATISFACTION)))
        control().emit(animal, "drank", mapOf("quality" to quality))
        return true
    }
}
