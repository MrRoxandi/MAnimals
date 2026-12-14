package dev.roxandi.manimals.core.content

import dev.roxandi.quill.core.ConfigMigration
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType

// Migrate each source before merging so a v2 removal also matches an inherited v1 tag.
private val tagMigration =
    ConfigMigration(1, 2) { root ->
        root.rewrite { key, value ->
            when (key) {
                "tags" -> {
                    tags(value)
                }

                "needs" -> {
                    value.rewrite { _, need ->
                        need.rewrite { field, item -> if (field == "diet") tags(item) else item }
                    }
                }

                else -> {
                    value
                }
            }
        } as MapNode
    }

internal fun migrateSpecies(root: MapNode): MapNode {
    val version = (root["config-version"] as? ScalarNode)?.value
    return if (version == null || version == tagMigration.from.toString()) tagMigration.transform(root) else root
}

private fun tags(node: RawNode): RawNode {
    if (node !is ListNode) return node
    return node.copy(
        items =
            node.items.map { item ->
                if (item !is ScalarNode || item.type != ScalarType.STRING) return@map item
                if (!item.value.startsWith('#') && !item.value.contains("\${")) {
                    item.copy(value = "#${item.value}")
                } else {
                    item
                }
            },
    )
}

private fun RawNode.rewrite(change: (String, RawNode) -> RawNode): RawNode =
    if (this is MapNode) {
        copy(
            entries =
                entries.mapValues { (key, entry) ->
                    entry.copy(value = change(key.trimEnd('+', '-', '!'), entry.value))
                },
        )
    } else {
        this
    }
