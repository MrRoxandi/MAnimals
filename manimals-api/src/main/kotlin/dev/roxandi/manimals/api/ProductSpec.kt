package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef

/**
 * One line of the `products:` section of a species (R-PRD-03). A product comes by a timer ([every]) or by an action
 * of a player with a [tool] (milking, shearing), at most once per [cooldown]; both may be set.
 */
public data class ProductSpec(
    /** The key in `products:`, such as `egg`. */
    public val id: String,
    /** The item that is given; the quality and the data of the animal are written into it (R-PRD-04). */
    public val item: ItemRef,
    /** How many items one product gives. */
    public val amount: IntRange = 1..1,
    /** Game ticks between two timer products; null for a product that only an action gives. */
    public val every: Long? = null,
    /** The item of the hand that gets the product on a right click, such as `minecraft:bucket`; null for none. */
    public val tool: String? = null,
    /** Game ticks before the product can come again; a timer product waits [every] anyway. */
    public val cooldown: Long = 0L,
    /** The station type where a timer product lands, such as `nest`; null drops it at the animal (R-STN-01). */
    public val station: String? = null,
    /** The action takes one [tool] from the hand of a player who is not in creative mode. */
    public val consumeTool: Boolean = false,
)
