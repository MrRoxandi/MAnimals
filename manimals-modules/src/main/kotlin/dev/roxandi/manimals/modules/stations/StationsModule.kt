package dev.roxandi.manimals.modules.stations

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.StationType
import dev.roxandi.manimals.api.StationUse

/**
 * The kinds of station of R-STN-01: a feeder, a drinker, a nest, an incubator, a stall, a coop and a hive. The module
 * only registers the types; the index of the stations in the world and the behaviors that use them belong to the core.
 */
public class StationsModule : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("stations")

    override fun onLoad(registries: Registries) {
        TYPES.forEach { (path, use) -> registries.stations.register(Type(NamespacedId.of(path), use)) }
    }

    private class Type(
        override val id: NamespacedId,
        override val use: StationUse,
    ) : StationType

    public companion object {
        /** The built-in station types and what an animal does at each, in the order a card shows them. */
        public val TYPES: Map<String, StationUse> =
            linkedMapOf(
                "feed" to StationUse.FEED,
                "water" to StationUse.DRINK,
                "nest" to StationUse.NONE,
                "incubator" to StationUse.NONE,
                "stall" to StationUse.HOME,
                "coop" to StationUse.NONE,
                "hive" to StationUse.NONE,
            )
    }
}
