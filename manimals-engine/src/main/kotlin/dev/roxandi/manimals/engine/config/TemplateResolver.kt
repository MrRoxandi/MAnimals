package dev.roxandi.manimals.engine.config

// TODO(Q-35): a limit against broken configs; real chains are a few templates long.
private const val MAX_CHAIN = 64

// What describes a file itself rather than its values.
private val HEADER = setOf("id", "abstract", "extends", "params")

/** The layers of a file with its templates, ready for [LayerStack]. */
data class Resolved(
    val abstract: Boolean,
    val layers: List<Layer>,
)

/**
 * `extends`, `abstract` and `params` (R-CFG-04 … R-CFG-06). [templates] by id are the files that may be extended
 * and [templateCategory] is where they live: `templates` for species, `behaviors` for behaviors.
 */
class TemplateResolver(
    private val templates: Map<String, MapNode>,
    private val templateCategory: String,
    private val patches: PatchApplier,
    private val constants: Map<String, RawNode>,
) {
    /** Null when anything is wrong; [diagnostics] tells what. */
    fun resolve(
        category: String,
        id: String,
        root: MapNode,
        diagnostics: MutableList<Diagnostic>,
    ): Resolved? {
        val before = diagnostics.size
        val chain = Chain(diagnostics)
        if (category == templateCategory) chain.path += id
        chain.parents(id, root)
        chain.layers += patches.apply(category, id, Layer(LayerKind.SPECIES, root))
        val abstract = flag(root["abstract"], diagnostics)

        // All parameters first: a template uses the values of its children.
        val substitutor = ParamSubstitutor(constants, diagnostics)
        chain.layers.forEach { layer -> layer.tree["params"]?.let(substitutor::declare) }
        if (diagnostics.size > before) return null
        val layers =
            chain.layers.map { (kind, tree) ->
                Layer(kind, substitutor.substitute(MapNode(tree.entries - HEADER, tree.pos)))
            }
        return Resolved(abstract, layers).takeIf { diagnostics.size == before }
    }

    private fun flag(
        node: RawNode?,
        diagnostics: MutableList<Diagnostic>,
    ): Boolean {
        val bool = (node as? ScalarNode)?.takeIf { it.type == ScalarType.BOOL }
        if (node != null && bool == null) {
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "abstract must be true or false", node.pos)
        }
        return bool?.value.toBoolean()
    }

    private inner class Chain(
        private val diagnostics: MutableList<Diagnostic>,
    ) {
        /** From the base templates to the closest ones. */
        val layers = ArrayList<Layer>()

        /** The templates being visited now, to find cycles. */
        val path = ArrayList<String>()

        // TODO(Q-35): a template reached twice applies once, where it is reached first.
        private val done = HashSet<String>()

        fun parents(
            id: String,
            root: MapNode,
        ) {
            val extends = root["extends"] ?: return
            val names = (extends as? ListNode)?.items ?: listOf(extends)
            names.forEach { visit(id.substringBefore(':', ""), it) }
        }

        private fun visit(
            pack: String,
            node: RawNode,
        ) {
            val name = (node as? ScalarNode)?.takeIf { it.type == ScalarType.STRING }?.value
            // TODO(Q-35): a pack file finds a template of its own pack before a template without a prefix.
            val id = name?.let { "$pack:$it".takeIf { own -> own in templates } ?: it }
            val root = templates[id]
            when {
                id == null || root == null -> {
                    val message = if (name == null) "extends takes template names" else "there is no template $name"
                    diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos)
                }

                id in path -> {
                    val cycle = (path.drop(path.indexOf(id)) + id).joinToString(" -> ")
                    diagnostics += Diagnostic(DiagnosticCode.EXTENDS_CYCLE, "extends cycle: $cycle", node.pos)
                }

                path.size >= MAX_CHAIN -> {
                    val message = "more than $MAX_CHAIN templates extend one another"
                    diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos)
                }

                id !in done -> {
                    path += id
                    parents(id, root)
                    path.removeLast()
                    done += id
                    layers += patches.apply(templateCategory, id, Layer(LayerKind.TEMPLATE, root))
                }
            }
        }
    }
}
