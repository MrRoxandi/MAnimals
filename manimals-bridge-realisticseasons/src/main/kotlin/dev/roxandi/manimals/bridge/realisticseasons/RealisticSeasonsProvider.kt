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
    /** The season of [world] as the plugin names it (`FALL`, `DISABLED`…), or null when it has none. */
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

    // The plugin calls autumn FALL and has DISABLED and RESTORE for a world without a calendar.
    override fun season(world: World): String? =
        glue
            .season(world)
            ?.lowercase()
            ?.let { if (it == "fall") Seasons.AUTUMN else it }
            ?.takeIf { it in Seasons.ALL }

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
 * The real API of the plugin (checked against RealisticSeasons 12.0.1): `SeasonsAPI.getInstance()`, then
 * `getSeason(World)`, an enum, and `getAirTemperature(Location)`, an int. The plugin publishes no artifact, so the
 * calls are looked up by name in the class the plugin loaded; an absent class or a changed method gives no season
 * instead of an error. It is excluded from coverage in `gradle/coverage-thresholds.toml`, as no unit test can load
 * the plugin.
 */
internal class ReflectiveSeasons : RealisticSeasonsGlue {
    private val api: Class<*>? by lazy { pluginClass() }

    private val seasonOf: java.lang.reflect.Method? by lazy { method("getSeason", World::class.java) }

    private val temperatureAt: java.lang.reflect.Method? by lazy {
        method("getAirTemperature", Location::class.java)
    }

    override fun season(world: World): String? = (call(seasonOf, world) as? Enum<*>)?.name

    override fun temperature(
        world: World,
        location: Location,
    ): Double? = (call(temperatureAt, location) as? Number)?.toDouble()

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
        parameter: Class<*>,
    ): java.lang.reflect.Method? = runCatching { api?.getMethod(name, parameter) }.getOrNull()

    // The instance is asked for on every call: the plugin builds it on enable, and a reload builds a new one.
    // A plugin that changed its API has no value for this world, not a broken tick.
    private fun call(
        method: java.lang.reflect.Method?,
        argument: Any,
    ): Any? =
        method?.let {
            runCatching { it.invoke(api?.getMethod("getInstance")?.invoke(null), argument) }.getOrNull()
        }

    private companion object {
        const val PLUGIN = "RealisticSeasons"
        const val API = "me.casperge.realisticseasons.api.SeasonsAPI"
    }
}
