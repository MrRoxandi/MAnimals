package dev.roxandi.manimals.bridge.miniplaceholders

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PlaceholderService
import dev.roxandi.manimals.api.Registries
import io.github.miniplaceholders.api.Expansion
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.tag.Tag
import org.bukkit.Bukkit
import org.bukkit.entity.Player

/** The name of the expansion: `<manimals_count>`. */
private const val NAME = "manimals"

/** The keys the tags show, without the `manimals_` prefix. */
internal val KEYS: Set<String> = setOf("count", "mount_stamina", "mount_speed", "mount_mood")

/**
 * The MiniPlaceholders bridge: `<manimals_count>` and the other tags of the same values as `%manimals_*%` (R-BRG-07).
 * It does nothing while MiniPlaceholders is not installed.
 */
public class MiniPlaceholdersBridge(
    private val version: String,
) : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("bridge/miniplaceholders")

    /** The expansion, once MiniPlaceholders is there; a test reads it. */
    public val expansion: Expansion?
        get() = built

    private var built: Expansion? = null

    override fun onLoad(registries: Registries) {
        if (Bukkit.getPluginManager().getPlugin(PLUGIN) == null) return
        val service = registries.placeholders.get(CORE) ?: return
        built =
            Expansion
                .builder(NAME)
                .author(AUTHOR)
                .version(version)
                .apply {
                    KEYS.forEach { key ->
                        audiencePlaceholder(key) { audience, _, _ -> tag(service, audience, key) }
                    }
                }.build()
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        expansion?.takeUnless { it.registered() }?.register()
    }

    override fun onDisable() {
        expansion?.takeIf { it.registered() }?.unregister()
    }

    private companion object {
        private const val PLUGIN = "MiniPlaceholders"
        private val CORE = NamespacedId.of("core")
    }
}

/** The tag `<manimals_[key]>` for [audience]: the value of the service, or nothing outside a player. */
internal fun tag(
    service: PlaceholderService,
    audience: Audience,
    key: String,
): Tag = Tag.selfClosingInserting(Component.text(service.value(key, audience as? Player).orEmpty()))

/** The author of the plugin, as the expansion shows it. */
internal const val AUTHOR = "Roxandi"
