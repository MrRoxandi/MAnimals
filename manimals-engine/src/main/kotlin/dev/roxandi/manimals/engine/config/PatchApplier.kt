package dev.roxandi.manimals.engine.config

private const val PATH_PARTS = 3

// A patch changes values; what the file is and what it extends stays.
private val FORBIDDEN = listOf("id", "extends", "abstract")

/** A file of `packs/[pack]/patches/`; [path] is below that folder, such as `fantasy_base/species/griffin.yml`. */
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
 * priority, so the pack with the higher priority wins.
 */
class PatchApplier(
    patches: List<PackPatch>,
    diagnostics: MutableList<Diagnostic>,
) {
    // TODO(Q-34): packs of equal priority apply in the order of their ids.
    private val byTarget: Map<Target, List<MapNode>> =
        patches
            .sortedWith(compareBy(PackPatch::priority, PackPatch::pack))
            .mapNotNull { patch -> target(patch, diagnostics)?.let { it to allowed(patch.root, diagnostics) } }
            .groupBy({ it.first }, { it.second })

    // TODO(Q-34): a patched template changes its children, and breeds and worlds still override a patch.

    /** [layer] of the file [id] of [category], followed by its patches. */
    fun apply(
        category: String,
        id: String,
        layer: Layer,
    ): List<Layer> = listOf(layer) + byTarget[Target(category, id)].orEmpty().map { Layer(layer.kind, it) }

    // TODO(Q-34): not an error, so a patch for a pack that is not installed does not stop a reload.

    /** Warnings for patches of files that [exists] does not know. */
    fun missingTargets(exists: (category: String, id: String) -> Boolean): List<Diagnostic> =
        byTarget
            .filterKeys { !exists(it.category, it.id) }
            .flatMap { (target, trees) ->
                val message = "there is no ${target.category} file ${target.id} to patch"
                trees.map { Diagnostic(DiagnosticCode.UNKNOWN_PATCH_TARGET, message, it.pos) }
            }

    // `<pack>/<category>/<path>`: only files of packs can be patched.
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
        return IdResolver.resolve(file, place, pack, diagnostics)?.let { Target(category, it) }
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
