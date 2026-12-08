package dev.roxandi.manimals.engine.config

// A limit against broken configs; real chains are a few templates long.
private const val MAX_CHAIN = 64

// What describes a file itself rather than its values.
private val HEADER = setOf("id", "abstract", "extends", "params")

/** The layers of a file with its templates, ready for [LayerStack]. */
data class Resolved(
    val abstract: Boolean,
    val layers: List<Layer>,
    /** The parameters after all `params:` blocks, for the compiler of a deferred section such as behavior. */
    val params: Map<String, RawNode> = emptyMap(),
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
    /** Null on an error; [diagnostics] tells what, and may also get warnings. */
    fun resolve(
        category: String,
        id: String,
        root: MapNode,
        diagnostics: MutableList<Diagnostic>,
        /** Parameters from outside: stronger than the templates, weaker than [root]. */
        inherited: Map<String, RawNode> = emptyMap(),
    ): Resolved? {
        val before = diagnostics.size
        val chain = Chain(diagnostics)
        if (category == templateCategory) chain.path += id
        chain.parents(id, root)
        val own = chain.layers.size
        chain.add(category, id, Layer(LayerKind.SPECIES, root))
        val abstract = flag(root["abstract"], diagnostics)

        // All parameters first: a template uses the values of its children.
        val substitutor = ParamSubstitutor(constants, diagnostics)
        chain.layers.forEachIndexed { index, layer ->
            if (index == own) substitutor.inherit(inherited)
            layer.tree["params"]?.let { substitutor.declare(it, chain.children[index]) }
        }
        if (failed(diagnostics, before)) return null
        val layers =
            chain.layers.map { (kind, tree) ->
                Layer(kind, substitutor.substitute(MapNode(tree.entries - HEADER, tree.pos)))
            }
        // The children of an abstract file may be the ones that use its parameters.
        if (!abstract) substitutor.warnUnused()
        return Resolved(abstract, layers, substitutor.values()).takeUnless { failed(diagnostics, before) }
    }

    private fun failed(
        diagnostics: List<Diagnostic>,
        before: Int,
    ) = diagnostics.drop(before).any { it.severity == Severity.ERROR }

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

        /** For each of [layers], whether it extends or patches another file. */
        val children = ArrayList<Boolean>()

        /** The templates being visited now, to find cycles. */
        val path = ArrayList<String>()

        // A template reached twice applies once, where it is reached first.
        private val done = HashSet<String>()

        /** The layer of one file and its patches. */
        fun add(
            category: String,
            id: String,
            layer: Layer,
        ) {
            val extends = "extends" in layer.tree.entries
            patches.apply(category, id, layer).forEachIndexed { index, added ->
                layers += added
                children += index > 0 || extends
            }
        }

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
            // A pack file finds a template of its own pack before a template without a prefix.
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
                    add(templateCategory, id, Layer(LayerKind.TEMPLATE, root))
                }
            }
        }
    }
}
