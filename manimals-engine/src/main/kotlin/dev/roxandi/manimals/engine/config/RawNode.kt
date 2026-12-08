package dev.roxandi.manimals.engine.config

/** A place in a config file. Line and column start at 1; the column counts characters. */
data class SourcePos(
    val file: String,
    val line: Int,
    val column: Int,
) {
    override fun toString(): String = "$file:$line:$column"
}

/** A parsed YAML value. An alias is the very node of its anchor, so it keeps the position of the anchor. */
sealed interface RawNode {
    val pos: SourcePos
}

/** The type of a scalar by the YAML 1.2 core schema; quoted and block scalars are strings. */
enum class ScalarType { NULL, BOOL, INT, FLOAT, STRING }

data class ScalarNode(
    val value: String,
    val type: ScalarType,
    override val pos: SourcePos,
) : RawNode

data class ListNode(
    val items: List<RawNode>,
    override val pos: SourcePos,
) : RawNode

data class MapEntry(
    val key: ScalarNode,
    val value: RawNode,
)

/** [entries] keep the order of the file. */
data class MapNode(
    val entries: Map<String, MapEntry>,
    override val pos: SourcePos,
) : RawNode {
    operator fun get(key: String): RawNode? = entries[key]?.value
}
