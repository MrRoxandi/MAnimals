package dev.roxandi.manimals.engine.config

private val SEGMENT = Regex("[a-z0-9_.-]+")
private val EXTENSIONS = listOf(".yml", ".yaml")

/** Stands for the built-in files in the paths of patches, so no content pack may have this id. */
internal const val BUILTIN_NAMESPACE = "manimals"

/** The id of a config file (R-CFG-02). */
object IdResolver {
    /**
     * [path] is relative to the root of the category, with `/` separators, such as `fantasy/griffin.yml`.
     * [pack] is the id of the content pack of the file. [root] is the parsed file, null when it is empty.
     */
    fun resolve(
        path: String,
        root: MapNode?,
        pack: String?,
        diagnostics: MutableList<Diagnostic>,
    ): String? {
        val extension = EXTENSIONS.firstOrNull(path::endsWith)
        val local = extension?.let(path::removeSuffix)
        val valid =
            local != null && local.split('/').all(::isName) &&
                (pack == null || (isName(pack) && pack != BUILTIN_NAMESPACE))
        if (!valid) {
            val message = """not a config path: only a-z, 0-9, "_", "-", "." and folders inside the category"""
            diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, message, root?.pos ?: SourcePos(path, 1, 1))
            return null
        }
        val id = if (pack == null) local else "$pack:$local"
        val written = root?.get("id")
        // A pack file may write its id with or without the prefix.
        val matches = written == null || (written as? ScalarNode)?.value.let { it == local || it == id }
        if (!matches) {
            diagnostics += Diagnostic(DiagnosticCode.ID_MISMATCH, "id must match the file path: $local", written.pos)
        }
        return id.takeIf { matches }
    }

    private fun isName(text: String) = SEGMENT.matches(text) && text != "." && text != ".."
}
