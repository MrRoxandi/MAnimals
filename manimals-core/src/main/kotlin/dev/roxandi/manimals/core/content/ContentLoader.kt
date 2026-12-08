package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.engine.config.AnsiStyle
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.LayerStack
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.PatchApplier
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.ScalarType
import dev.roxandi.manimals.engine.config.SchemaRegistry
import dev.roxandi.manimals.engine.config.SchemaValidator
import dev.roxandi.manimals.engine.config.Severity
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.TemplateResolver
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.manimals.engine.config.format
import dev.roxandi.manimals.engine.expr.Curve
import dev.roxandi.manimals.engine.expr.readCurves
import java.io.IOException
import java.nio.file.FileSystemException

/** Compiles one merged content file into the typed things of the snapshot; a compiler may add diagnostics. */
public fun interface ContentCompiler {
    public fun compile(
        category: String,
        id: String,
        tree: MapNode,
        diagnostics: MutableList<Diagnostic>,
    )
}

/** What one load found and, when it succeeded and was published, the new snapshot. */
public class LoadReport(
    public val diagnostics: List<Diagnostic>,
    public val snapshot: CoreSnapshot?,
    /** False while no section schema is registered, so a misspelled key goes unnoticed. */
    public val keysChecked: Boolean = true,
) {
    /** True when at least one error keeps the content from being published. */
    public val failed: Boolean get() = diagnostics.any { it.severity == Severity.ERROR }
}

/** The snapshot the core publishes: the merged trees of all files, plus what the compilers built. */
public class CoreSnapshot(
    public override val revision: Long,
    public val files: Map<String, MapNode>,
    public val diagnostics: List<Diagnostic>,
    /** The curves of all `curves.yml`, for the expression compiler. */
    public val curves: Map<String, Curve> = emptyMap(),
) : ContentSnapshot {
    public companion object {
        /** The snapshot before any content was loaded; a failed first load still gives modules something. */
        public fun empty(): CoreSnapshot = CoreSnapshot(0, emptyMap(), emptyList())
    }
}

/**
 * The content pipeline: read the files, parse them into trees with positions, merge the templates, validate against
 * the schemas of the core, modules and bridges, compile, and publish a new [CoreSnapshot] only when nothing failed.
 * Every diagnostic, warnings included, goes to [log]. A failed load keeps the previous snapshot (R-CFG-12).
 */
public class ContentLoader(
    private val sources: List<ContentSource>,
    private val schemas: SchemaRegistry,
    private val compilers: List<ContentCompiler> = emptyList(),
    private val config: () -> String? = { null },
    private val log: (String) -> Unit = {},
) {
    @Volatile
    private var published: CoreSnapshot? = null

    private var revision: Long = 0

    /** The snapshot in use, or null before the first successful load. */
    public fun snapshot(): CoreSnapshot? = published

    /** Loads and, when there are no errors, publishes a new snapshot. */
    public fun reload(): LoadReport = load(publish = true)

    /** Runs the whole pipeline without publishing; a dry run of [reload]. */
    public fun validate(): LoadReport = load(publish = false)

    private fun load(publish: Boolean): LoadReport {
        val diagnostics = mutableListOf<Diagnostic>()
        val files =
            try {
                mergeSources()
            } catch (e: IOException) {
                val place = SourcePos((e as? FileSystemException)?.file ?: "content", 1, 1)
                diagnostics += Diagnostic(DiagnosticCode.YAML_SYNTAX, "cannot read content: ${e.message}", place)
                return finish(diagnostics, null)
            }
        val (curveFiles, categoryFiles) = files.partition { it.category.isEmpty() }
        val curves = curves(curveFiles, diagnostics)
        val parsed = parse(categoryFiles, diagnostics)
        if (schemas.root.fields.isEmpty()) {
            log(
                "MAnimals: no section schemas are registered; content keys are not checked",
            )
        }
        val origins = files.associate { "${it.category}/${it.id}" to it.origin }
        val patches = PatchApplier(emptyList(), diagnostics) { category, id -> origins["$category/$id"] }
        val templates =
            parsed.values.filter { it.file.category == "templates" }.associate { it.file.id to it.root }
        val constants = constants(diagnostics)
        val merged = LinkedHashMap<String, MapNode>()
        parsed.forEach { (key, file) ->
            val category = file.file.category
            val id = file.file.id
            val tree = resolve(category, id, file.root, templates, patches, constants, diagnostics) ?: return@forEach
            merged[key] = tree
        }
        merged.entries.forEach { (key, tree) ->
            val category = key.substringBefore('/')
            val id = key.substringAfter('/')
            compilers.forEach { it.compile(category, id, tree, diagnostics) }
        }
        val errors = diagnostics.any { it.severity == Severity.ERROR }
        val snapshot =
            if (publish && !errors) {
                revision++
                CoreSnapshot(revision, merged, diagnostics.toList(), curves).also { published = it }
            } else {
                null
            }
        return finish(diagnostics, snapshot)
    }

    private fun mergeSources(): List<ContentFile> {
        val byKey = LinkedHashMap<String, ContentFile>()
        // Kept as they are: ignored files to be reported, and every `curves.yml`, which merge curve by curve.
        val others = ArrayList<ContentFile>()
        sources.forEach { source ->
            source.files().forEach {
                val replaces = it.extension == "yml" && it.category.isNotEmpty()
                if (replaces) byKey["${it.category}/${it.id}"] = it else others += it
            }
        }
        return byKey.values.toList() + others
    }

    /** A later source replaces a curve as a whole; points of two files are never mixed. */
    private fun curves(
        files: List<ContentFile>,
        diagnostics: MutableList<Diagnostic>,
    ): Map<String, Curve> {
        val result = LinkedHashMap<String, Curve>()
        files.forEach { file ->
            parse(listOf(file), diagnostics).values.forEach { result += readCurves(it.root, diagnostics) }
        }
        return result
    }

    private class Parsed(
        val file: ContentFile,
        val root: MapNode,
    )

    private fun parse(
        files: List<ContentFile>,
        diagnostics: MutableList<Diagnostic>,
    ): Map<String, Parsed> {
        val result = LinkedHashMap<String, Parsed>()
        files.forEach { file ->
            if (file.extension != "yml") {
                diagnostics += ignored(file, "the file is not read: content files end with .yml")
                return@forEach
            }
            val loaded = YamlLoader.load(file.path, file.text)
            diagnostics += loaded.diagnostics
            val root = loaded.root
            when {
                root is MapNode -> {
                    result["${file.category}/${file.id}"] = Parsed(file, root)
                }

                loaded.diagnostics.isNotEmpty() -> {
                    // The syntax error is reported already.
                }

                root == null || (root is ScalarNode && root.type == ScalarType.NULL) -> {
                    diagnostics += ignored(file, "the file is empty")
                }

                else -> {
                    diagnostics +=
                        Diagnostic(DiagnosticCode.WRONG_VALUE, "a content file is a map of keys", root.pos)
                }
            }
        }
        return result
    }

    private fun resolve(
        category: String,
        id: String,
        root: MapNode,
        templates: Map<String, MapNode>,
        patches: PatchApplier,
        constants: Map<String, RawNode>,
        diagnostics: MutableList<Diagnostic>,
    ): MapNode? {
        if (category !in TEMPLATED) return root
        val resolved =
            TemplateResolver(templates, "templates", patches, constants).resolve(category, id, root, diagnostics)
        // The sections are those of a species: a template or an abstract species is only a part of one.
        return resolved?.let {
            val merged = LayerStack.merge(it.layers, diagnostics)
            if (category == "species" && !it.abstract) validate(merged, diagnostics) else merged
        }
    }

    /** The `constants:` of `config.yml`; a broken config is a diagnostic like any other. */
    private fun constants(diagnostics: MutableList<Diagnostic>): Map<String, RawNode> {
        val text =
            try {
                config()
            } catch (e: IOException) {
                diagnostics +=
                    Diagnostic(
                        DiagnosticCode.YAML_SYNTAX,
                        "cannot read config.yml: ${e.message}",
                        SourcePos("config.yml", 1, 1),
                    )
                null
            } ?: return emptyMap()
        val loaded = YamlLoader.load("config.yml", text)
        diagnostics += loaded.diagnostics
        val node = (loaded.root as? MapNode)?.get("constants") as? MapNode
        return node?.entries?.mapValues { it.value.value } ?: emptyMap()
    }

    private fun validate(
        tree: MapNode,
        diagnostics: MutableList<Diagnostic>,
    ): MapNode =
        if (schemas.root.fields.isEmpty()) {
            tree
        } else {
            SchemaValidator(schemas, diagnostics).validate(tree)
        }

    private fun finish(
        diagnostics: List<Diagnostic>,
        snapshot: CoreSnapshot?,
    ): LoadReport {
        format(diagnostics, AnsiStyle).forEach(log)
        return LoadReport(diagnostics, snapshot, schemas.root.fields.isNotEmpty())
    }

    private companion object {
        // A behavior file is resolved by the behavior compiler, which has its own template registry.
        private val TEMPLATED: Set<String> = setOf("species", "templates")
    }
}

private fun ignored(
    file: ContentFile,
    message: String,
) = Diagnostic(DiagnosticCode.IGNORED_FILE, message, SourcePos(file.path, 1, 1))
