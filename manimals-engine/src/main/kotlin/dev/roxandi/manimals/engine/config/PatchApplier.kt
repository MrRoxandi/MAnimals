package dev.roxandi.manimals.engine.config

private const val PATH_PARTS = 3

// A patch changes values; what the file is and what it extends stays.
private val FORBIDDEN = listOf("id", "extends", "abstract")

/** Where a config file comes from. */
enum class FileOrigin {
    /** Shipped in the jar of the plugin. */
    BUILTIN,

    /** A file of a content pack. */
    PACK,

    /** Written or replaced by the server owner: packs never change it. */
    SERVER,
}

/**
 * A file of `packs/[pack]/patches/`. [path] is below that folder: `<pack>/<category>/<file>.yml` for a file of
 * another pack, such as `fantasy_base/species/griffin.yml`, and `manimals/<category>/<file>.yml` for a built-in one.
 */
data class PackPatch(
    val pack: String,
    val priority: Int,
    val path: String,
    val root: MapNode,
)

private data class Target(
    val category: String,
    val id: String,
)

/**
 * Patches of content packs (R-CFG-08): each one is a layer right after the file it patches, in the order of
 * priority, so the pack with the higher priority wins. [origin] tells whose the file [id] of a category is,
 * null when there is no such file.
 */
class PatchApplier(
    patches: List<PackPatch>,
    diagnostics: MutableList<Diagnostic>,
    private val origin: (category: String, id: String) -> FileOrigin?,
) {
    // Packs of equal priority apply in the order of their ids.
    private val byTarget: Map<Target, List<MapNode>> =
        patches
            .sortedWith(compareBy(PackPatch::priority, PackPatch::pack))
            .mapNotNull { patch -> target(patch, diagnostics)?.let { it to allowed(patch.root, diagnostics) } }
            .groupBy({ it.first }, { it.second })

    /**
     * [layer] of the file [id] of [category], followed by its patches unless the server owner wrote it. So a patched
     * template changes its children, and breeds and worlds still override a patch.
     */
    fun apply(
        category: String,
        id: String,
        layer: Layer,
    ): List<Layer> {
        val trees = byTarget[Target(category, id)].takeIf { origin(category, id) != FileOrigin.SERVER }
        return listOf(layer) + trees.orEmpty().map { Layer(layer.kind, it) }
    }

    /**
     * Warnings for the patches that apply to nothing: the file is missing or belongs to the server owner. Not
     * errors, so a patch for a pack that is not installed does not stop a reload.
     */
    fun skippedPatches(): List<Diagnostic> =
        byTarget.flatMap { (target, trees) ->
            val name = "${target.category} file ${target.id}"
            val reason =
                when (origin(target.category, target.id)) {
                    null -> "there is no $name to patch"
                    FileOrigin.SERVER -> "the $name belongs to the server and is not patched"
                    else -> null
                }
            reason?.let { message -> trees.map { Diagnostic(DiagnosticCode.SKIPPED_PATCH, message, it.pos) } }.orEmpty()
        }

    // `<pack or manimals>/<category>/<file>`.
    private fun target(
        patch: PackPatch,
        diagnostics: MutableList<Diagnostic>,
    ): Target? {
        val parts = patch.path.split('/', limit = PATH_PARTS)
        if (parts.size < PATH_PARTS) {
            val message = "a patch path is <pack>/<category>/<file>.yml"
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, patch.root.pos)
            return null
        }
        val (pack, category, file) = parts
        // The root only gives the diagnostic the place of the patch; patches have no `id`.
        val place = MapNode(emptyMap(), patch.root.pos)
        val namespace = pack.takeUnless { it == BUILTIN_NAMESPACE }
        return IdResolver.resolve(file, place, namespace, diagnostics)?.let { Target(category, it) }
    }

    private fun allowed(
        root: MapNode,
        diagnostics: MutableList<Diagnostic>,
    ): MapNode {
        FORBIDDEN.mapNotNull { root.entries[it] }.forEach {
            val message = "a patch cannot set ${it.key.value}"
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, it.key.pos)
        }
        return MapNode(root.entries - FORBIDDEN.toSet(), root.pos)
    }
}
