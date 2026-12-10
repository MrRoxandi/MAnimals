package dev.roxandi.manimals.api.providers

import dev.roxandi.manimals.api.RegistryEntry
import org.bukkit.Location
import org.bukkit.block.Block

/**
 * The plantings of another plugin, which an animal eats, fertilizes and tills (R-BRG-05). The core has none of its
 * own; a bridge registers one, and without it the words `@crop`, `eat_crop`, `fertilize` and `till` are off. Crops
 * as food need no bridge: the items of the other plugin reach the diet through [ItemProvider] and the item tags.
 */
public interface CropProvider : RegistryEntry {
    /**
     * The plantings of this provider within [radius] blocks of [center], in the chunks that are loaded. The targeter
     * `@crop` calls it on the thread of the animal, from its decision.
     */
    public fun cropsAround(
        center: Location,
        radius: Double,
    ): List<Crop>

    /**
     * The planting at [block], or null when nothing of this provider grows there. Call it on the thread of the block.
     */
    public fun cropAt(block: Block): Crop?

    /**
     * Takes the ripe planting as a mouthful of the animal (R-PRD-01): it is gone afterwards. False for nothing eaten.
     */
    public fun eat(crop: Crop): Boolean

    /** Feeds the planting the manure of an animal, so that it grows faster. False when the planting takes none. */
    public fun fertilize(crop: Crop): Boolean

    /** Turns [block] into the farmland the plantings of this provider grow on. False when it cannot be tilled. */
    public fun till(block: Block): Boolean
}

/** One planting of a [CropProvider] (R-BRG-05): where it is, what grows there and whether it is ripe. */
public data class Crop(
    /** The block the planting is in. */
    public val block: Block,
    /** The planting as a `provider:id` reference, such as `customcrops:tomato`; an eaten mouthful is named by it. */
    public val id: String,
    /** The planting has reached its last stage: it can be eaten or harvested. */
    public val ripe: Boolean,
)
