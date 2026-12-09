package dev.roxandi.manimals.bridge.placeholderapi

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PlaceholderService
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.providers.PlaceholderProvider
import me.clip.placeholderapi.PlaceholderAPI
import me.clip.placeholderapi.expansion.PlaceholderExpansion
import org.bukkit.Bukkit
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player

/** The identifier of the expansion: `%manimals_count%`. */
private const val IDENTIFIER = "manimals"

/** The keys the expansion shows, without the `manimals_` prefix. */
internal val KEYS: Set<String> = setOf("count", "mount_stamina", "mount_speed", "mount_mood")

/**
 * The PlaceholderAPI bridge: the `%manimals_*%` placeholders and the provider behind `papi()` (R-BRG-07). It does
 * nothing while PlaceholderAPI is not installed; the words that need it are off then (MA-CFG-030, R-CFG-11).
 * [register] and [unregister] take the expansion to PlaceholderAPI; a test replaces them.
 */
public class PlaceholderApiBridge(
    private val version: String,
    private val register: (PlaceholderExpansion) -> Unit = { it.register() },
    private val unregister: (PlaceholderExpansion) -> Unit = { it.unregister() },
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("bridge/placeholderapi")

    /** The expansion, once PlaceholderAPI is there; a test reads it. */
    public val expansion: ManimalsExpansion?
        get() = built

    private var built: ManimalsExpansion? = null

    private var registered = false

    override fun onLoad(registries: Registries) {
        if (!loaded()) return
        val service = registries.placeholders.get(CORE) ?: return
        registries.placeholderProviders.register(PapiProvider, override = true)
        built = ManimalsExpansion(service, version)
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        if (!loaded() || registered) return
        val expansion = built ?: return
        register(expansion)
        registered = true
    }

    override fun onDisable() {
        if (!registered) return
        built?.let(unregister)
        registered = false
    }

    private fun loaded(): Boolean = Bukkit.getPluginManager().getPlugin(PLUGIN) != null

    private companion object {
        private const val PLUGIN = "PlaceholderAPI"
        private val CORE = NamespacedId.of("core")
    }
}

/** The values of the core service as the placeholders of PlaceholderAPI. */
public class ManimalsExpansion(
    private val service: PlaceholderService,
    private val version: String,
) : PlaceholderExpansion() {
    override fun getIdentifier(): String = IDENTIFIER

    override fun getAuthor(): String = AUTHOR

    override fun getVersion(): String = version

    // The expansion belongs to this plugin, so it stays after a reload of PlaceholderAPI.
    override fun persist(): Boolean = true

    override fun getPlaceholders(): List<String> = KEYS.map { "%${IDENTIFIER}_$it%" }

    override fun onRequest(
        player: OfflinePlayer?,
        params: String,
    ): String? =
        KEYS.firstOrNull { it == params.lowercase() }?.let { key ->
            service.value(key, player as? Player).orEmpty()
        }
}

/** `papi('%…%')` of the DSL: the placeholders of PlaceholderAPI for the rider of the animal. */
internal object PapiProvider : PlaceholderProvider {
    override val id: NamespacedId = NamespacedId.of("placeholderapi")

    override fun replace(
        text: String,
        player: Player?,
    ): String = if (player == null) text else PlaceholderAPI.setPlaceholders(player, text)
}

/** The author of the plugin, as the expansion shows it. */
internal const val AUTHOR = "Roxandi"
