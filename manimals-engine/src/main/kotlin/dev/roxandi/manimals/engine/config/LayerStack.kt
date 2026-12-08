package dev.roxandi.manimals.engine.config

/**
 * The layers of values in the order of R-CFG-03, each overriding the ones before. The last layer of that rule,
 * the genes and character of one animal, is not a config tree and is applied at run time.
 */
enum class LayerKind {
    DEFAULTS,

    // TODO(Q-32): by the rule a template that sets a value hides the multiplier of the preset.
    PRESET,
    TEMPLATE,
    SPECIES,
    BREED,
    WORLD,
}

data class Layer(
    val kind: LayerKind,
    val tree: MapNode,
)

object LayerStack {
    /**
     * Layers of one kind keep their order. The source of each value of the result is the position of its node,
     * which is what `inspect --source` shows.
     */
    fun merge(
        layers: List<Layer>,
        diagnostics: MutableList<Diagnostic>,
    ): MapNode {
        val merger = Merger(diagnostics)
        val empty = MapNode(emptyMap(), layers.firstOrNull()?.tree?.pos ?: SourcePos("", 1, 1))
        return layers.sortedBy { it.kind }.fold(empty) { merged, layer -> merger.merge(merged, layer.tree) }
    }
}
