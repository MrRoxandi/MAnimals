package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.CropProvider
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.LootProvider
import dev.roxandi.manimals.api.providers.PlaceholderProvider
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.api.providers.SeasonProvider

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

/** All registries of the plugin, one typed property for each; a registry appears together with its entry type. */
public interface Registries {
    /** The codecs of the data that modules keep on animals. */
    public val moduleData: Registry<ModuleDataCodec<*>>

    /** The states of behaviors written in code, `class: <id>`. */
    public val behaviorStates: Registry<BehaviorStateType>

    /** The kinds of need a species may declare in its `needs:` section (R-NEED). */
    public val needs: Registry<NeedType>

    /** The axes of character (R-PERS-01); the five standard ones and any an addon adds. */
    public val personalityAxes: Registry<PersonalityAxis>

    /** The kinds of emotion a behavior may name (R-EMO-01). */
    public val emotions: Registry<EmotionType>

    /**
     * The item providers, the vanilla one and those of the bridges. A bridge registers its provider here in
     * `onLoad`; after that the set is frozen and the content tags are expanded through it.
     */
    public val itemProviders: ItemProviders

    /** The values the placeholder bridges show; the core registers `manimals:core`. */
    public val placeholders: Registry<PlaceholderService>

    /** The plugin whose placeholders `papi()` reads; the core keeps its own until a bridge replaces it. */
    public val placeholderProviders: Registry<PlaceholderProvider>

    /**
     * The plugins that tell the season of a world (R-BRG-02). A bridge registers its provider in `onLoad`; without
     * one the core reports no season, and the season words of the content are off.
     */
    public val seasonProviders: Registry<SeasonProvider>

    /** The protection plugin that tells what regions allow (R-BRG-04). A bridge registers its provider in `onLoad`. */
    public val protectionProviders: Registry<ProtectionProvider>

    /**
     * The loot plugins whose tables a species may name in `death_loot:` (R-BRG-06). A table of a provider that is
     * not registered is not reached; the own `drops:` of the species stay the drop of a server without one.
     */
    public val lootProviders: Registry<LootProvider>

    /** The tabs of the animal card (P2-08), one entry per module that has a tab. */
    public val guiTabs: Registry<GuiTab>

    /** The kinds of station an animal looks for (R-STN-01); `stations.blocks` maps blocks to them. */
    public val stations: Registry<StationType>

    /** The crossing of two animals into a newborn (P3-02); the built-in `manimals:genetics` registers here. */
    public val genetics: Registry<Genetics>

    /**
     * The plantings of the crop plugin, which `@crop`, `eat_crop`, `fertilize` and `till` reach (R-BRG-05). Empty
     * without the bridge; crops as food still work through the item tags.
     */
    public val cropProviders: Registry<CropProvider>
}
