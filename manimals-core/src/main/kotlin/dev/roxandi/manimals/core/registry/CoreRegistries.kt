package dev.roxandi.manimals.core.registry

import dev.roxandi.manimals.api.BehaviorStateType
import dev.roxandi.manimals.api.EmotionType
import dev.roxandi.manimals.api.Genetics
import dev.roxandi.manimals.api.GuiTab
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.NeedType
import dev.roxandi.manimals.api.PersonalityAxis
import dev.roxandi.manimals.api.PlaceholderService
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.Registry
import dev.roxandi.manimals.api.RegistryEntry
import dev.roxandi.manimals.api.StationType
import dev.roxandi.manimals.api.providers.CropProvider
import dev.roxandi.manimals.api.providers.LootProvider
import dev.roxandi.manimals.api.providers.PlaceholderProvider
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.api.providers.SeasonProvider
import dev.roxandi.manimals.core.items.CoreItemProviders

/**
 * A registry of one kind. A second registration of an id needs `override = true`; two overrides are decided by their
 * priority (the greater wins, an equal priority goes to the later one) and every conflict is logged. After [freeze]
 * any change throws [IllegalStateException], so a module cannot add a type once the content was compiled.
 */
public class SimpleRegistry<T : RegistryEntry>(
    private val kind: String,
    private val log: (String) -> Unit = {},
) : Registry<T> {
    private val entries = LinkedHashMap<NamespacedId, T>()
    private val decorators = HashMap<NamespacedId, MutableList<Decorator<T>>>()
    private var frozen: Boolean = false

    private class Decorator<T>(
        val priority: Int,
        val apply: (T) -> T,
    )

    public override fun get(id: NamespacedId): T? {
        val base = entries[id] ?: return null
        return decorators[id].orEmpty().fold(base) { current, decorator -> decorator.apply(current) }
    }

    public override fun all(): Collection<T> = entries.keys.mapNotNull(::get)

    public override fun register(
        entry: T,
        override: Boolean,
    ) {
        writable("register")
        val old = entries[entry.id]
        when {
            old == null -> {
                entries[entry.id] = entry
            }

            !override -> {
                throw IllegalStateException("$kind ${entry.id} is registered twice; pass override = true")
            }

            entry.priority >= old.priority -> {
                entries[entry.id] = entry
                log("$kind ${entry.id}: priority ${entry.priority} replaces priority ${old.priority}")
            }

            else -> {
                log("$kind ${entry.id}: priority ${entry.priority} ignored, priority ${old.priority} stays")
            }
        }
    }

    public override fun decorate(
        id: NamespacedId,
        priority: Int,
        decorator: (T) -> T,
    ) {
        writable("decorate")
        if (id !in entries) throw IllegalArgumentException("cannot decorate $kind $id: it is not registered")
        val list = decorators.getOrPut(id) { ArrayList() }
        list += Decorator(priority, decorator)
        list.sortBy { it.priority }
    }

    /** Stops every change; reads keep working. */
    public fun freeze() {
        frozen = true
    }

    public val isFrozen: Boolean get() = frozen

    private fun writable(action: String) {
        check(!frozen) { "the $kind registry is frozen; $action is too late" }
    }
}

/** The registries of the core. */
public class CoreRegistries(
    log: (String) -> Unit = {},
) : Registries {
    public override val moduleData: SimpleRegistry<ModuleDataCodec<*>> = SimpleRegistry("module data", log)

    public override val behaviorStates: SimpleRegistry<BehaviorStateType> = SimpleRegistry("behavior state", log)

    public override val needs: SimpleRegistry<NeedType> = SimpleRegistry("need", log)

    public override val personalityAxes: SimpleRegistry<PersonalityAxis> = SimpleRegistry("character axis", log)

    public override val emotions: SimpleRegistry<EmotionType> = SimpleRegistry("emotion", log)

    public override val itemProviders: CoreItemProviders = CoreItemProviders()

    public override val placeholders: SimpleRegistry<PlaceholderService> = SimpleRegistry("placeholders", log)

    public override val placeholderProviders: SimpleRegistry<PlaceholderProvider> =
        SimpleRegistry("placeholder provider", log)

    public override val lootProviders: SimpleRegistry<LootProvider> = SimpleRegistry("loot provider", log)

    public override val seasonProviders: SimpleRegistry<SeasonProvider> = SimpleRegistry("season provider", log)

    public override val protectionProviders: SimpleRegistry<ProtectionProvider> =
        SimpleRegistry("protection provider", log)

    public override val guiTabs: SimpleRegistry<GuiTab> = SimpleRegistry("GUI tab", log)
    public override val stations: SimpleRegistry<StationType> = SimpleRegistry("station type", log)
    public override val cropProviders: SimpleRegistry<CropProvider> = SimpleRegistry("crop provider", log)
    public override val genetics: SimpleRegistry<Genetics> = SimpleRegistry("genetics", log)

    /** Freezes every registry after the modules have registered their types. */
    public fun freeze() {
        moduleData.freeze()
        behaviorStates.freeze()
        needs.freeze()
        personalityAxes.freeze()
        emotions.freeze()
        itemProviders.freeze()

        placeholders.freeze()
        placeholderProviders.freeze()
        lootProviders.freeze()
        seasonProviders.freeze()
        protectionProviders.freeze()
        guiTabs.freeze()
        stations.freeze()
        cropProviders.freeze()
        genetics.freeze()
    }
}
