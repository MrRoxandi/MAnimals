package dev.roxandi.manimals.api

/** A type that a registry holds: a need, a gene, a mechanic, a movement controller and so on. */
public interface RegistryEntry {
    /** The id the type is registered under. */
    public val id: NamespacedId

    /**
     * The priority of this entry. When two entries claim the same id with `override = true`, the greater priority
     * wins; with equal priorities the one registered later wins.
     */
    public val priority: Int get() = 0
}

/**
 * A typed registry. Modules receive it in [AnimalModule.onLoad] and register their types; the registries are frozen
 * after all modules have loaded, and then any change throws [IllegalStateException].
 */
public interface Registry<T : RegistryEntry> {
    /** The entry of [id], with its decorators applied, or null when nothing is registered. */
    public fun get(id: NamespacedId): T?

    /** Every entry, in registration order, each with its decorators applied. */
    public fun all(): Collection<T>

    /**
     * Registers [entry]. A second entry of the same id needs `override = true`; without it the call throws
     * [IllegalStateException]. An override of a lower priority than the current entry is ignored and logged.
     */
    public fun register(
        entry: T,
        override: Boolean = false,
    )

    /**
     * Adds a decorator to [id]: it receives the current entry and returns the one that replaces it, like middleware.
     * Decorators run from the lowest [priority] to the highest, so the greater priority has the last word. The id
     * must be registered already, otherwise the call throws [IllegalArgumentException].
     */
    public fun decorate(
        id: NamespacedId,
        priority: Int = 0,
        decorator: (T) -> T,
    )
}

/**
 * All registries of the plugin. [kind] is one of [RegistryKinds]; an unknown name is a typo and throws
 * [IllegalArgumentException] instead of returning an empty registry.
 */
public interface Registries {
    /** The registry of [kind]; the unused type parameter is checked by the caller that knows its entries. */
    public fun <T : RegistryEntry> registry(kind: String): Registry<T>
}

/** The names of the registries of `ARCHITECTURE` §4. */
public object RegistryKinds {
    public const val NEED: String = "need"
    public const val GENE: String = "gene"
    public const val TRAIT: String = "trait"
    public const val PERSONALITY: String = "personality"
    public const val ACTIVITY: String = "activity"
    public const val EMOTION: String = "emotion"
    public const val MECHANIC: String = "mechanic"
    public const val TARGETER: String = "targeter"
    public const val CONDITION: String = "condition"
    public const val TRIGGER: String = "trigger"
    public const val BEHAVIOR_STATE: String = "behavior_state"
    public const val MOVEMENT: String = "movement"
    public const val INPUT: String = "input"
    public const val NAVIGATOR: String = "navigator"
    public const val TAMING: String = "taming"
    public const val PROFESSION: String = "profession"
    public const val PRODUCT: String = "product"
    public const val STATION: String = "station"
    public const val DISEASE: String = "disease"
    public const val SKIN: String = "skin"
    public const val COSMETIC_SLOT: String = "cosmetic_slot"
    public const val COSMETIC_RENDERER: String = "cosmetic_renderer"
    public const val BONE_TAG: String = "bone_tag"
    public const val ANIMATION_RESOLVER: String = "animation_resolver"
    public const val ITEM_PROVIDER: String = "item_provider"
    public const val LOOT_PROVIDER: String = "loot_provider"
    public const val FORMULA: String = "formula"
    public const val GUI_TAB: String = "gui_tab"
    public const val COMMAND: String = "command"
    public const val PLACEHOLDER: String = "placeholder"
    public const val STORAGE: String = "storage"

    /** Every known kind, in a stable order. */
    public val ALL: List<String> =
        listOf(
            NEED,
            GENE,
            TRAIT,
            PERSONALITY,
            ACTIVITY,
            EMOTION,
            MECHANIC,
            TARGETER,
            CONDITION,
            TRIGGER,
            BEHAVIOR_STATE,
            MOVEMENT,
            INPUT,
            NAVIGATOR,
            TAMING,
            PROFESSION,
            PRODUCT,
            STATION,
            DISEASE,
            SKIN,
            COSMETIC_SLOT,
            COSMETIC_RENDERER,
            BONE_TAG,
            ANIMATION_RESOLVER,
            ITEM_PROVIDER,
            LOOT_PROVIDER,
            FORMULA,
            GUI_TAB,
            COMMAND,
            PLACEHOLDER,
            STORAGE,
        )
}
