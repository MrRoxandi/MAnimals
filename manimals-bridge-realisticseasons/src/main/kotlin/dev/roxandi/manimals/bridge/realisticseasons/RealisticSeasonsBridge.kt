package dev.roxandi.manimals.bridge.realisticseasons

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.providers.SeasonProvider

/**
 * The calendar of RealisticSeasons: `season`, `temperature`, `season_change` and the `seasons:` multipliers of a need
 * are there only while this bridge is loaded (R-BRG-02). The bridge is added to the plugin only when the plugin is
 * installed and `bridges.realisticseasons` is not false, so its API is never touched on a server without it.
 */
public class RealisticSeasonsBridge(
    /** Builds the provider; a test passes its own, as no RealisticSeasons runs there. */
    private val provider: () -> SeasonProvider = { RealisticSeasonsProvider(ReflectiveSeasons()) },
) : AnimalModule {
    override val id: NamespacedId = RealisticSeasonsProvider.ID

    override fun onLoad(registries: Registries) {
        registries.seasonProviders.register(provider())
    }
}
