package dev.roxandi.manimals.bridge.realisticseasons

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.SeasonProvider
import dev.roxandi.manimals.api.providers.Seasons
import org.bukkit.Location
import org.bukkit.World

/**
 * The calendar of RealisticSeasons behind an interface, so that the provider is testable without the plugin. A server
 * without the plugin never builds this bridge, so its API is never reached on one (R-BRG-01).
 */
internal interface RealisticSeasonsGlue {
    /** The season of [world] as the plugin names it, or null when it has no calendar for the world. */
    fun season(world: World): String?

    /** The temperature at [location], or null when the plugin has no value for the place. */
    fun temperature(
        world: World,
        location: Location,
    ): Double?
}

/**
 * The `SeasonProvider` of the bridge: the names the plugin uses become the words of `Seasons`, and a place without a
 * temperature stays without one, so a condition on it is simply false (R-EXP-06).
 */
internal class RealisticSeasonsProvider(
    private val glue: RealisticSeasonsGlue,
) : SeasonProvider {
    override val id: NamespacedId = ID

    override fun season(world: World): String? = glue.season(world)?.lowercase()?.takeIf { it in Seasons.ALL }

    override fun temperature(
        world: World,
        location: Location,
    ): Double? = glue.temperature(world, location)?.takeIf { it.isFinite() }

    internal companion object {
        /** The id of the provider and of the module of this bridge. */
        val ID: NamespacedId = NamespacedId.of("bridge/realisticseasons")
    }
}

/**
 * The real API of the plugin. RealisticSeasons is closed source and ships no artifact, so its static calls are looked
 * up in the class that the plugin loaded; an absent class or a changed method gives no season instead of an error. It
 * is excluded from coverage in `gradle/coverage-thresholds.toml`, as no unit test can load the plugin.
 */
internal class ReflectiveSeasons : RealisticSeasonsGlue {
    private val api: Class<*>? by lazy { pluginClass() }

    private val seasonOf: java.lang.reflect.Method? by lazy { method("getSeason", 1) }

    private val temperatureAt: java.lang.reflect.Method? by lazy { method("getTemperature", 2) }

    private val temperatureOf: java.lang.reflect.Method? by lazy { method("getTemperature", 1) }

    override fun season(world: World): String? = call(seasonOf, world) as? String

    override fun temperature(
        world: World,
        location: Location,
    ): Double? {
        // The temperature of a place counts the biome and the height; a plugin without it gives the one of the world.
        val value = temperatureAt?.let { call(it, world, location) } ?: temperatureOf?.let { call(it, world) }
        return (value as? Number)?.toDouble()
    }

    // The API lives in the jar of its plugin, which the class loader of MAnimals cannot see.
    private fun pluginClass(): Class<*>? =
        runCatching {
            org.bukkit.Bukkit
                .getPluginManager()
                .getPlugin(PLUGIN)
                ?.javaClass
                ?.classLoader
                ?.loadClass(API)
        }.getOrNull()

    private fun method(
        name: String,
        parameters: Int,
    ): java.lang.reflect.Method? =
        api
            ?.methods
            ?.firstOrNull { it.name == name && it.parameterCount == parameters }

    // A plugin that changed its API has no value for this world, not a broken tick.
    private fun call(
        method: java.lang.reflect.Method?,
        vararg args: Any,
    ): Any? =
        method?.let {
            runCatching { it.invoke(null, *args) }.getOrNull()
        }

    private companion object {
        const val PLUGIN = "RealisticSeasons"
        const val API = "me.ajneb97.api.RealisticSeasonsAPI"
    }
}
