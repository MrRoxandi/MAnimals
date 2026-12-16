package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.core.i18n.Localization
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType

private val NAMED_FILES = setOf("species", "templates", "breeds", "variants")
private val MESSAGE = Regex("""^\s*(?:message|actionbar)\{\s*text\s*=\s*([^{},"']+?)\s*}""")

/** Only display fields: for instance the name of an animation or a behavior variable is an identifier. */
internal class LanguageLiterals(
    localization: Localization,
    private val english: Map<String, String>,
) {
    private val keys = localization.ids.flatMap { localization.keys(it) }.toSet() + english.keys
    val additions = linkedMapOf<String, String>()
    private val edits = mutableMapOf<ScalarNode, String>()

    fun extract(file: ContentFile): String? {
        if (file.extension != "yml" || file.category !in NAMED_FILES + "behaviors") return null
        val tree = requireNotNull(mapping(file.path, file.text)) { "Invalid ${file.path}" }
        val prefix = "${file.category}.${file.id.replace('/', '.')}"
        edits.clear()
        if (file.category == "behaviors") {
            behavior(tree, prefix)
        } else {
            names(tree, prefix)
            tree["behavior"]?.let { behavior(it, "$prefix.behavior") }
        }
        return if (edits.isEmpty()) {
            null
        } else {
            editScalars(file.text, edits).also {
                requireNotNull(mapping(file.path, it)) { "Cannot safely edit ${file.path}" }
            }
        }
    }

    private fun names(
        tree: MapNode,
        prefix: String,
    ) {
        literal(tree["name"], "$prefix.name")
        for (section in listOf("breeds", "variants", "skins")) {
            val map = tree[section] as? MapNode ?: continue
            val entries = if (section == "skins") map["available"] as? MapNode else map
            entries?.entries?.forEach { (id, entry) ->
                (entry.value as? MapNode)?.let { names(it, "$prefix.$section.$id") }
            }
        }
    }

    private fun behavior(
        node: RawNode,
        path: String,
    ) {
        when (node) {
            is MapNode -> {
                when ((node["mechanic"] as? ScalarNode)?.value) {
                    "message", "actionbar" -> literal(node["text"], "$path.text")
                    "emote" -> literal(node["icon"], "$path.icon")
                    else -> node.entries.forEach { (key, entry) -> behavior(entry.value, "$path.$key") }
                }
            }

            is ListNode -> {
                node.items.forEachIndexed { index, item -> behavior(item, "$path.$index") }
            }

            is ScalarNode -> {
                val match = MESSAGE.find(node.value)?.groups?.get(1) ?: return
                literal(node, "$path.text", match.range)
            }
        }
    }

    private fun literal(
        node: RawNode?,
        key: String,
        range: IntRange? = null,
    ) {
        if (node !is ScalarNode || node.type != ScalarType.STRING) return
        val value = range?.let { node.value.substring(it) } ?: node.value
        if (value in keys || value == key || !plain(value)) return
        require(key !in additions && (key !in english || english[key] == value)) { "Duplicate language key: $key" }
        if (key !in english) additions[key] = value
        edits[node] = quote(range?.let { node.value.replaceRange(it, key) } ?: key)
    }

    private fun plain(value: String) = value.isNotBlank() && "\${" !in value && '\n' !in value
}
