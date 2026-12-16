package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.SourcePos

private val FILES = listOf("items", "diet", "entities")

private const val VANILLA = "minecraft"

/**
 * Expands `tags/`: `#name` is another tag of the same file, `provider:id` an item of any provider. Every entry is
 * checked now, so a tag that names an absent plugin or an unknown item is a diagnostic with its position, not a
 * surprise in a tick.
 */
public class TagResolver(
    private val providers: ItemProviders,
    private val diagnostics: MutableList<Diagnostic>,
) {
    public fun resolve(files: Map<String, MapNode>): Tags {
        val groups = files.entries.groupBy { it.key.substringBefore(':', "") }
        val items = linkedMapOf<String, Set<String>>()
        val diet = linkedMapOf<String, Set<String>>()
        val entities = linkedMapOf<String, Set<String>>()
        for ((pack, group) in groups) {
            val tags = resolveGroup(group.associate { it.key.substringAfter(':') to it.value })
            val prefix = if (pack.isEmpty()) "" else "$pack:"
            items += tags.items.mapKeys { prefix + it.key }
            diet += tags.diet.mapKeys { prefix + it.key }
            entities += tags.entities.mapKeys { prefix + it.key }
        }
        return Tags(items, diet, entities)
    }

    private fun resolveGroup(files: Map<String, MapNode>): Tags {
        files.filterKeys { it !in FILES }.forEach { (id, tree) ->
            diagnostics +=
                Diagnostic(
                    DiagnosticCode.IGNORED_FILE,
                    "tags/ has items.yml, diet.yml and entities.yml; tags/$id.yml is not read",
                    tree.pos,
                )
        }
        val items = expand(files["items"], Entry.Item)
        return Tags(
            items = items,
            diet = expand(files["diet"], Entry.Diet(items)),
            entities = expand(files["entities"], Entry.Entity),
        )
    }

    /** What an entry of a tag names besides another tag of the same file. */
    private sealed interface Entry {
        /** A `provider:id` item. */
        data object Item : Entry

        /** A `#name` diet tag, a bare name of an item tag, or a `provider:id` item. */
        class Diet(
            val itemTags: Map<String, Set<String>>,
        ) : Entry

        /** A `minecraft:type` entity, without the namespace in the result. */
        data object Entity : Entry
    }

    @Suppress("CyclomaticComplexMethod", "ReturnCount")
    private fun expand(
        file: MapNode?,
        entry: Entry,
    ): Map<String, Set<String>> {
        if (file == null) return emptyMap()
        val result = LinkedHashMap<String, Set<String>>()
        val visiting = LinkedHashSet<String>()

        fun tag(
            name: String,
            at: SourcePos,
        ): Set<String> {
            result[name]?.let { return it }
            if (!visiting.add(name)) {
                wrong(at, "the tag $name contains itself: ${visiting.joinToString(" -> ")} -> $name")
                return emptySet()
            }
            val list = file[name] as? ListNode
            val expanded = LinkedHashSet<String>()
            if (list == null) {
                val node = file[name]
                if (node != null) {
                    wrong(node.pos, "the tag $name is a list of entries")
                } else {
                    wrong(at, "there is no tag $name in this file")
                }
            } else {
                list.items.forEach { node ->
                    val text = scalar(node)
                    if (text == null) {
                        wrong(node.pos, "a tag entry is a text")
                        return@forEach
                    }
                    if (text.startsWith("#")) {
                        expanded += tag(text.removePrefix("#"), node.pos)
                    } else {
                        expanded += leaf(text, entry, node.pos)
                    }
                }
            }
            visiting.remove(name)
            result[name] = expanded
            return expanded
        }

        file.entries.forEach { (name, entryOfName) -> tag(name, entryOfName.key.pos) }
        return result
    }

    private fun leaf(
        text: String,
        entry: Entry,
        at: SourcePos,
    ): Collection<String> =
        when (entry) {
            Entry.Item -> {
                listOfNotNull(item(text, at))
            }

            Entry.Entity -> {
                listOfNotNull(entity(text, at))
            }

            is Entry.Diet -> {
                when {
                    ':' in text -> {
                        listOfNotNull(item(text, at))
                    }

                    text in entry.itemTags -> {
                        entry.itemTags[text].orEmpty()
                    }

                    else -> {
                        wrong(at, "there is no item tag $text in tags/items.yml")
                        emptySet()
                    }
                }
            }
        }

    private fun entity(
        text: String,
        at: SourcePos,
    ): String? {
        val type = text.removePrefix("$VANILLA:")
        if (':' in type) {
            missing(text.substringBefore(':'), at)
            return null
        }
        return type
    }

    private fun item(
        text: String,
        at: SourcePos,
    ): String? {
        val ref = ItemRef.parse(text)
        val provider = ref?.let { providers.get(it.provider) }
        when {
            ref == null -> wrong(at, "an item is written provider:id, such as minecraft:wheat; $text has no provider")
            provider == null -> missing(ref.provider, at)
            provider.item(ref.id, 1) == null -> wrong(at, "there is no item $ref")
            else -> return ref.toString()
        }
        return null
    }

    private fun missing(
        provider: String,
        at: SourcePos,
    ) {
        diagnostics +=
            Diagnostic(
                DiagnosticCode.MISSING_PLUGIN,
                "the item provider $provider is not installed: the entry is skipped",
                at,
            )
    }

    private fun wrong(
        at: SourcePos,
        message: String,
    ) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, at)
    }

    private fun scalar(node: RawNode): String? = (node as? ScalarNode)?.value
}
