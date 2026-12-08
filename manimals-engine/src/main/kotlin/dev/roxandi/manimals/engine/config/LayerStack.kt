package dev.roxandi.manimals.engine.config

/**
 * The layers of values in the order of R-CFG-03, each overriding the ones before. The genes and character of one
 * animal are not a config tree and are applied at run time.
 */
enum class LayerKind {
    DEFAULTS,
    TEMPLATE,
    SPECIES,
    BREED,
    WORLD,

    /** The realism preset: only multipliers, applied to what all other layers gave. */
    PRESET,
}

data class Layer(
    val kind: LayerKind,
    val tree: MapNode,
)

// What a preset file says about itself.
private val FILE_KEYS = setOf("id", "config-version")

object LayerStack {
    /**
     * Layers of one kind keep their order. The source of each value of the result is the position of its node,
     * which is what `inspect --source` shows. [cosmetic] is for the files of `cosmetics/`.
     */
    fun merge(
        layers: List<Layer>,
        diagnostics: MutableList<Diagnostic>,
        cosmetic: Boolean = false,
    ): MapNode {
        val merger = Merger(diagnostics, cosmetic)
        val empty = MapNode(emptyMap(), layers.firstOrNull()?.tree?.pos ?: SourcePos("", 1, 1))
        return layers.sortedBy { it.kind }.fold(empty) { merged, (kind, tree) ->
            if (kind == LayerKind.PRESET) {
                merger.scale(merged, MapNode(tree.entries - FILE_KEYS, tree.pos))
            } else {
                merger.merge(merged, tree)
            }
        }
    }
}
