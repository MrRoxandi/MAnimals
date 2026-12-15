package dev.roxandi.manimals.testkit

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

/** The registries of a module test: a module registers into them and reads them back, without the plugin. */
public class FakeRegistries : Registries {
    override val moduleData: Registry<ModuleDataCodec<*>> = FakeRegistry()
    override val behaviorStates: Registry<BehaviorStateType> = FakeRegistry()
    override val placeholders: Registry<PlaceholderService> = FakeRegistry()
    override val placeholderProviders: Registry<PlaceholderProvider> = FakeRegistry()
    override val lootProviders: Registry<LootProvider> = FakeRegistry()
    override val seasonProviders: Registry<SeasonProvider> = FakeRegistry()
    override val protectionProviders: Registry<ProtectionProvider> = FakeRegistry()
    override val guiTabs: Registry<GuiTab> = FakeRegistry()
    override val needs: Registry<NeedType> = FakeRegistry()
    override val personalityAxes: Registry<PersonalityAxis> = FakeRegistry()
    override val emotions: Registry<EmotionType> = FakeRegistry()
    override val stations: Registry<StationType> = FakeRegistry()
    override val cropProviders: Registry<CropProvider> = FakeRegistry()
    override val genetics: Registry<Genetics> = FakeRegistry()
    override val itemProviders: ItemProviders get() = error("not used")
}

/** [Registry] over a map: the same rules of override and decorators as the core, without freezing. */
public class FakeRegistry<T : RegistryEntry> : Registry<T> {
    private val entries = LinkedHashMap<NamespacedId, T>()
    private val decorators = HashMap<NamespacedId, MutableList<Pair<Int, (T) -> T>>>()

    override fun get(id: NamespacedId): T? {
        val base = entries[id] ?: return null
        return decorators[id].orEmpty().sortedBy { it.first }.fold(base) { entry, (_, decorate) -> decorate(entry) }
    }

    override fun all(): Collection<T> = entries.keys.mapNotNull(::get)

    override fun register(
        entry: T,
        override: Boolean,
    ) {
        check(override || entry.id !in entries) { "${entry.id} is registered twice" }
        entries[entry.id] = entry
    }

    override fun decorate(
        id: NamespacedId,
        priority: Int,
        decorator: (T) -> T,
    ) {
        require(id in entries) { "cannot decorate $id: it is not registered" }
        decorators.getOrPut(id) { ArrayList() } += priority to decorator
    }
}
