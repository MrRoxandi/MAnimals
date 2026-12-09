package dev.roxandi.manimals.engine.feeding

/**
 * Which items an animal eats (R-PRD-01). A ration is a name of `tags/diet.yml`; the tags are already expanded to
 * `provider:id` references, so an item of any provider belongs to a ration through its item tags.
 */
public object Ration {
    /** Whether [item] (`provider:id`) belongs to any ration of [diet]. */
    public fun matches(
        diet: Collection<String>,
        tags: Map<String, Set<String>>,
        item: String,
    ): Boolean = diet.any { item in items(tags, it) }

    /**
     * Whether [item] is the favourite food of R-PRD-02. The favourite is written as an item reference
     * (`minecraft:wheat`) or as a ration name (`grain`).
     */
    public fun favorite(
        favorite: String?,
        tags: Map<String, Set<String>>,
        item: String,
    ): Boolean {
        if (favorite == null) return false
        return if (':' in favorite) {
            favorite == item
        } else if (favorite in tags) {
            item in items(tags, favorite)
        } else {
            "minecraft:$favorite" == item
        }
    }

    private fun items(
        tags: Map<String, Set<String>>,
        ration: String,
    ): Set<String> = tags[ration.removePrefix("#")].orEmpty()
}

/** The quality of food, 1…5, and what it multiplies (R-PRD-02). */
public object FoodQuality {
    /** The lowest quality of a food. */
    public const val MIN: Int = 1

    /** The highest quality of a food. */
    public const val MAX: Int = 5

    /** The quality that gives the written number of satisfaction and weight. */
    public const val NORMAL: Int = 3

    /** The multiplier of the satisfaction and the weight gain of a food of [quality]. */
    public fun multiplier(quality: Int): Double = quality.coerceIn(MIN, MAX).toDouble() / NORMAL

    /** The satisfaction of a food of [quality] when a normal one gives [gain]. */
    public fun satiety(
        quality: Int,
        gain: Double,
    ): Double = gain * multiplier(quality)

    /** The weight gain of a food of [quality] when a normal one gives [gain]. */
    public fun weight(
        quality: Int,
        gain: Double,
    ): Double = gain * multiplier(quality)
}
