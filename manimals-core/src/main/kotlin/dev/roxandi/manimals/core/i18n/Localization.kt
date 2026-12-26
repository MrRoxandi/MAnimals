package dev.roxandi.manimals.core.i18n

import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.YamlLoader
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The text for players, from `lang/<locale>.yml` (R-CFG-14). The language is the one of the client of the player,
 * then its language without the country, then [FALLBACK]. A key that no language has is shown as it is and named once
 * in the log: an administrator sees what is missing instead of an empty line.
 */
public class Localization(
    /** The texts by language, such as `ru` → `command.reload.done` → the line. */
    private val languages: Map<String, Map<String, String>>,
    private val log: (String) -> Unit = {},
) {
    private val warned = ConcurrentHashMap.newKeySet<String>()

    /** The languages of this localization, such as `en` and `ru`. */
    public val ids: Set<String> get() = languages.keys

    /** The keys of the language of [file], such as all of `en`; empty for a language without a file. */
    public fun keys(file: String): Set<String> = languages[file]?.keys.orEmpty()

    internal fun withOverrides(files: Map<String, MapNode>): Localization {
        val overrides = of(files, log).languages
        return Localization(languages + overrides.mapValues { (id, lines) -> languages[id].orEmpty() + lines }, log)
    }

    /** The line of [key] in [locale]; `{name}` in the text takes the matching value. A null locale is [FALLBACK]. */
    public fun line(
        key: String,
        locale: Locale?,
        values: Map<String, String> = emptyMap(),
    ): String = fill(find(key, locale) ?: missing(key), values)

    /** The line of [key] in the language of [player], which is the language of the client. */
    public fun line(
        key: String,
        player: CommandSender?,
        values: Map<String, String> = emptyMap(),
    ): String = line(key, (player as? Player)?.locale(), values)

    /** The lines of [key], split at the line breaks of the text; for a block such as the usage. */
    public fun lines(
        key: String,
        player: CommandSender?,
        values: Map<String, String> = emptyMap(),
    ): List<String> = line(key, player, values).split('\n')

    /**
     * The text of [key] in [locale], or null when no language has that key. A literal of a config is looked up the
     * same way and stays a literal when no language has it, so this never logs.
     */
    public fun find(
        key: String,
        locale: Locale?,
    ): String? =
        locale?.let { languages[it.toString().lowercase(Locale.ROOT)] }?.get(key)
            ?: locale?.let { languages[it.language.lowercase(Locale.ROOT)] }?.get(key)
            ?: languages[FALLBACK]?.get(key)

    /** The text of [key] in the language of [player]; null when no language has that key. */
    public fun find(
        key: String,
        player: CommandSender?,
    ): String? = find(key, (player as? Player)?.locale())

    private fun missing(key: String): String {
        if (warned.add(key)) log("MAnimals: no lang key \"$key\" in ${ids.sorted()}; the key is shown")
        return key
    }

    private fun fill(
        text: String,
        values: Map<String, String>,
    ): String = values.entries.fold(text) { line, (name, value) -> line.replace("{$name}", value) }

    public companion object {
        /** The language of the built-in text and of every language without a file. */
        public const val FALLBACK: String = "en"

        /** The localization of [files], keyed by `lang/<locale>` as the content pipeline names them. */
        public fun of(
            files: Map<String, MapNode>,
            log: (String) -> Unit = {},
        ): Localization =
            Localization(
                files
                    .filterKeys { it.startsWith("lang/") }
                    .entries
                    .groupBy {
                        it.key
                            .removePrefix("lang/")
                            .substringAfter(':')
                            .lowercase(Locale.ROOT)
                    }.mapValues { (_, group) ->
                        buildMap {
                            for ((key, root) in group) {
                                val pack = key.removePrefix("lang/").substringBefore(':', "")
                                val prefix = if (pack.isEmpty()) "" else "$pack:"
                                for ((name, value) in flatten(root)) put(prefix + name, value)
                            }
                        }
                    },
                log,
            )

        /** The languages that ship in the jar, for the time before the content is loaded and for the tests. */
        public fun builtin(log: (String) -> Unit = {}): Localization =
            Localization(
                // In development the plugin and the core have separate content roots.
                listOf("en", "ru")
                    .mapNotNull { id ->
                        val path = "/content/lang/$id.yml"
                        val stream = Localization::class.java.getResourceAsStream(path) ?: return@mapNotNull null
                        val loaded = YamlLoader.load(path, stream.bufferedReader().use { it.readText() })
                        loaded.diagnostics.forEach { log("MAnimals: ${it.message}") }
                        (loaded.root as? MapNode)?.let { id to flatten(it) }
                    }.toMap(),
                log,
            )
    }
}

/** The keys of a language file, `command.usage.spawn`, down to their text; a list is not text. */
internal fun flatten(
    root: MapNode,
    prefix: String = "",
): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    root.entries.forEach { (name, entry) ->
        val key = if (prefix.isEmpty()) name else "$prefix.$name"
        when (val node = entry.value) {
            is MapNode -> result += flatten(node, key)
            is ScalarNode -> if (node.type != ScalarType.NULL) result[key] = node.value else Unit
            else -> Unit
        }
    }
    return result
}
