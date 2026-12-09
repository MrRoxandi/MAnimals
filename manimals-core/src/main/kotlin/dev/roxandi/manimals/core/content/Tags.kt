package dev.roxandi.manimals.core.content

/**
 * The tags of `tags/`, expanded once per load. Item tags are `provider:id` references, so an item of any plugin
 * that offers an [dev.roxandi.manimals.api.providers.ItemProvider] belongs to a tag.
 */
public class Tags(
    /** `tags/items.yml`: item tag → items. */
    public val items: Map<String, Set<String>> = emptyMap(),
    /** `tags/diet.yml`: ration → items, through the item tags. */
    public val diet: Map<String, Set<String>> = emptyMap(),
    /** `tags/entities.yml`: tag → entity types, without `minecraft:`. */
    public val entities: Map<String, Set<String>> = emptyMap(),
) {
    // The tags of an entity type, which `near` and `sense` ask for.
    private val byType: Map<String, Set<String>> =
        entities.entries
            .flatMap { (tag, types) -> types.map { it to tag } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.toSet() }

    /** The tags the entity type [type] is in; [type] is a key without `minecraft:`. */
    public fun ofEntity(type: String): Set<String> = byType[type].orEmpty()
}
