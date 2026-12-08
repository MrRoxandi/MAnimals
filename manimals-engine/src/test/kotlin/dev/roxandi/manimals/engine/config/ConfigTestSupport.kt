package dev.roxandi.manimals.engine.config

import org.junit.jupiter.api.Assertions.assertEquals

internal fun yaml(
    text: String,
    file: String = "test.yml",
): MapNode {
    val result = YamlLoader.load(file, text.trimIndent())
    assertEquals(emptyList<Diagnostic>(), result.diagnostics)
    return result.root as MapNode
}

/** The tree without positions, for comparing values. */
internal fun plain(node: RawNode?): Any? =
    when (node) {
        null -> null
        is ScalarNode -> if (node.type == ScalarType.NULL) null else node.value
        is ListNode -> node.items.map(::plain)
        is MapNode -> node.entries.mapValues { plain(it.value.value) }
    }

internal fun List<Diagnostic>.codes() = map { it.code.id }

/** For tests where no file belongs to the server owner. */
internal val noServerFiles: (String, String) -> FileOrigin? = { _, _ -> FileOrigin.PACK }
