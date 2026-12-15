package dev.roxandi.manimals.modules.shared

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
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.LootProvider
import dev.roxandi.manimals.api.providers.PlaceholderProvider
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.api.providers.SeasonProvider

/** A registry that only remembers what was registered; enough to check the built-in modules. */
internal class ListRegistry<T : RegistryEntry> : Registry<T> {
    val entries = LinkedHashMap<NamespacedId, T>()

    override fun get(id: NamespacedId): T? = entries[id]

    override fun all(): Collection<T> = entries.values

    override fun register(
        entry: T,
        override: Boolean,
    ) {
        entries[entry.id] = entry
    }

    override fun decorate(
        id: NamespacedId,
        priority: Int,
        decorator: (T) -> T,
    ) = Unit
}

/** The registries of the API with nothing but the entries a test registers. */
internal class FakeRegistries : Registries {
    override val moduleData: Registry<ModuleDataCodec<*>> = ListRegistry()
    override val behaviorStates: Registry<BehaviorStateType> = ListRegistry()
    override val needs: Registry<NeedType> = ListRegistry()
    override val personalityAxes: Registry<PersonalityAxis> = ListRegistry()
    override val emotions: Registry<EmotionType> = ListRegistry()
    override val itemProviders: ItemProviders get() = error("not used")
    override val placeholders: Registry<PlaceholderService> = ListRegistry()
    override val placeholderProviders: Registry<PlaceholderProvider> = ListRegistry()
    override val lootProviders: Registry<LootProvider> = ListRegistry()
    override val seasonProviders: Registry<SeasonProvider> = ListRegistry()
    override val protectionProviders: Registry<ProtectionProvider> = ListRegistry()
    override val guiTabs: Registry<GuiTab> = ListRegistry()
    override val stations: Registry<StationType> = ListRegistry()
    override val cropProviders: Registry<CropProvider> = ListRegistry()
    override val genetics: Registry<Genetics> = ListRegistry()
}
