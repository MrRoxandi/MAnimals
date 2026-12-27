package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.core.behavior.BehaviorContent
import dev.roxandi.manimals.core.behavior.BehaviorSettings
import dev.roxandi.manimals.core.behavior.BehaviorSources
import dev.roxandi.manimals.core.behavior.CompiledBehaviors
import dev.roxandi.manimals.core.behavior.SpeciesBehavior
import dev.roxandi.manimals.core.behavior.behaviorSettings
import dev.roxandi.manimals.core.card.cardSettings
import dev.roxandi.manimals.core.db.DatabaseSettings
import dev.roxandi.manimals.core.db.dbSettings
import dev.roxandi.manimals.core.feeding.FeedingSettings
import dev.roxandi.manimals.core.feeding.feedingSettings
import dev.roxandi.manimals.core.i18n.flatten
import dev.roxandi.manimals.core.items.CoreItemProviders
import dev.roxandi.manimals.core.population.Habitat
import dev.roxandi.manimals.core.population.HabitatCompiler
import dev.roxandi.manimals.core.simulation.SimulationSettings
import dev.roxandi.manimals.core.simulation.simulationSettings
import dev.roxandi.manimals.core.stations.StationSettings
import dev.roxandi.manimals.core.stations.stationSettings
import dev.roxandi.manimals.engine.behavior.CompiledBehavior
import dev.roxandi.manimals.engine.config.AnsiStyle
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.engine.config.IdResolver
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.format
import dev.roxandi.manimals.engine.expr.Curve
import dev.roxandi.manimals.engine.expr.readCurves
import dev.roxandi.manimals.engine.model.AnimationSettings
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.LayerStack
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.MergeRules
import dev.roxandi.quill.core.PatchApplier
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SchemaRegistry
import dev.roxandi.quill.core.SchemaValidator
import dev.roxandi.quill.core.Severity
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.TemplateResolver
import dev.roxandi.quill.core.YamlLoader
import java.io.IOException
import java.nio.file.FileSystemException

/** Compiles the merged content files into the typed things of the snapshot; a compiler may add diagnostics. */
public fun interface ContentCompiler {
    /** [files] by `category/id`, without abstract species and the files that already have an error. */
    public fun compile(
        files: Map<String, MapNode>,
        diagnostics: MutableList<Diagnostic>,
    ): Map<NamespacedId, CompiledSpecies>
}

/** What one load found and, when it succeeded and was published, the new snapshot. */
public class LoadReport(
    public val diagnostics: List<Diagnostic>,
    public val snapshot: CoreSnapshot?,
    /** False while no section schema is registered, so a misspelled key goes unnoticed. */
    public val keysChecked: Boolean = true,
    public val matrix: List<String> = emptyList(),
    public val candidates: Map<NamespacedId, CompiledSpecies> = emptyMap(),
    internal val profileMatrix: Map<String, List<String>> = emptyMap(),
) {
    /** True when at least one error keeps the content from being published. */
    public val failed: Boolean get() = diagnostics.any { it.severity == Severity.ERROR }
}

// TODO(Q-88): the default of `storage.flush`, 30 seconds.
internal const val DEFAULT_FLUSH_PERIOD = 600L

/** The snapshot the core publishes: the merged trees of all files, plus what the compilers built. */
public class CoreSnapshot(
    public override val revision: Long,
    public val files: Map<String, MapNode>,
    public val diagnostics: List<Diagnostic>,
    /** The curves of all `curves.yml`, for the expression compiler. */
    public val curves: Map<String, Curve> = emptyMap(),
    public val species: Map<NamespacedId, CompiledSpecies> = emptyMap(),
    /** `storage.flush` of `config.yml` in ticks: how often loaded animals are saved. */
    public val flushPeriod: Long = DEFAULT_FLUSH_PERIOD,
    /** `animation` of `config.yml`. */
    public val animation: AnimationSettings = AnimationSettings(),
    /** The behaviors of the species that have one. */
    public val behaviors: Map<NamespacedId, CompiledBehavior> = emptyMap(),
    /** `behavior` of `config.yml`. */
    public val behavior: BehaviorSettings = BehaviorSettings(),
    /** `simulation` of `config.yml`: the levels of detail, the budget and the catch-up. */
    public val simulation: SimulationSettings = SimulationSettings(),
    /** `feeding` of `config.yml`: what a normal food gives and what a mouthful of grass is worth (R-PRD-02). */
    public val feeding: FeedingSettings = FeedingSettings(),
    /** `tags/`: the item tags, the rations and the entity tags, expanded through the item providers. */
    public val tags: Tags = Tags(),
    /** `card` of `config.yml`: the animal card on Shift+right-click and the nameplate (P2-08). */
    public val card: CardSettings = CardSettings(),
    /** `stations` of `config.yml`: the radius of a search, the blocks of the stations and the dirt of a stall. */
    public val stations: StationSettings = StationSettings(),
    /** The behavior of a stage of a species that adds templates with `stages.<stage>.behavior` (P3-01). */
    public val stageBehaviors: Map<NamespacedId, Map<String, CompiledBehavior>> = emptyMap(),
    /** `db` of `config.yml`: the database the pedigree and the journal are stored in (P3-03). */
    public val db: DatabaseSettings = DatabaseSettings(),
    /** The cosmetics of `cosmetics/` by id (P4-05). */
    public val cosmetics: Map<String, dev.roxandi.manimals.api.Cosmetic> = emptyMap(),
    public val devMode: Boolean = false,
    override val moduleSettings: MapNode? = null,
    public val profiles: Map<String, AnimalProfile> = emptyMap(),
    public val modelPackId: java.util.UUID? = null,
    public val populations: Map<String, Habitat> = emptyMap(),
    override val interactions: List<dev.roxandi.manimals.api.InteractionDefinition> = emptyList(),
    public val recallOnTravel: Boolean = false,
) : ContentSnapshot,
    dev.roxandi.manimals.engine.config.ModuleSettings {
    public companion object {
        /** An empty snapshot for standalone callers. */
        public fun empty(): CoreSnapshot = CoreSnapshot(0, emptyMap(), emptyList())
    }
}

/**
 * The content pipeline: read the files, parse them into trees with positions, merge the templates, validate against
 * the schemas of the core, modules and bridges, compile, and publish a new [CoreSnapshot] only when nothing failed.
 * Every diagnostic, warnings included, goes to [log]. A failed load keeps the previous snapshot (R-CFG-12).
 */
@Suppress("TooManyFunctions")
public class ContentLoader(
    private val sources: List<ContentSource>,
    private val schemas: SchemaRegistry,
    private val compiler: ContentCompiler = ContentCompiler { _, _ -> emptyMap() },
    private val config: () -> String? = { null },
    private val behaviors: BehaviorContent? = null,
    private val items: ItemProviders = CoreItemProviders(),
    private val dataRoot: java.nio.file.Path? = null,
    private val backend: () -> dev.roxandi.manimals.api.providers.ModelBackend? = { null },
    private val plugins: () -> Map<String, String> = { emptyMap() },
    private val modules: ModuleFiles? = null,
    private val implementations: Modules? = null,
    private val log: (String) -> Unit = {},
) {
    @Volatile
    private var published: CoreSnapshot? = null

    private var revision: Long = 0

    internal var packs: Map<String, PackInfo> = emptyMap()
        private set

    /** The snapshot in use, or null before the first successful load. */
    public fun snapshot(): CoreSnapshot? = published

    /** Loads and, when there are no errors, publishes a new snapshot. */
    public fun reload(): LoadReport = load(publish = true)

    internal fun toggle(
        id: String,
        enabled: Boolean,
    ): LoadReport = load(true, id to enabled)

    /** Runs the whole pipeline without publishing; a dry run of [reload]. */
    public fun validate(): LoadReport = load(publish = false)

    private fun load(
        publish: Boolean,
        change: Pair<String, Boolean>? = null,
    ): LoadReport {
        val diagnostics = mutableListOf<Diagnostic>()
        val batch = ContentPacks(dataRoot?.resolve("packs"), change, diagnostics)
        return try {
            batch.read(plugins)
            compile(publish, batch, diagnostics)
        } catch (e: IOException) {
            val place = SourcePos((e as? FileSystemException)?.file ?: "content", 1, 1)
            diagnostics += Diagnostic(DiagnosticCode.YAML_SYNTAX, "cannot read content: ${e.message}", place)
            finish(diagnostics, null)
        }
    }

    @Suppress("LongMethod")
    private fun compile(
        publish: Boolean,
        batch: ContentPacks,
        diagnostics: MutableList<Diagnostic>,
    ): LoadReport {
        val edits = dataRoot?.let { ConfigFiles(it) }
        val details = mutableListOf<String>().takeUnless { publish }
        val files = preparedSources(edits, details) + batch.files
        val (curveFiles, categoryFiles) = files.partition { it.category.isEmpty() }
        val curves = curves(curveFiles, diagnostics)
        val parsed = parse(categoryFiles, diagnostics)
        if (schemas.section("species") == null) {
            log(
                "MAnimals: no section schemas are registered; content keys are not checked",
            )
        }
        val patchSink = DiagnosticSink()
        batch.avoidCollisions(categoryFiles)
        val patches = PatchApplier(batch.targeted(parsed.mapValues { it.value.file }), patchSink, batch.info.keys)
        diagnostics += patchSink.diagnostics
        val templates = parsed.values.filter { it.file.category == "templates" }.associate { it.file.id to it.root }
        val settings = mergedSettings(diagnostics, edits, details)
        val packId = modelPackId(settings, diagnostics)
        val devMode = flag(settings?.get("dev-mode"), "dev-mode", diagnostics)
        val travel = flag((settings?.get("whistle") as? MapNode)?.get("on_travel"), "whistle.on_travel", diagnostics)
        val constants = (settings?.get("constants") as? MapNode)?.entries?.mapValues { it.value.value }.orEmpty()
        val flushPeriod = flushPeriod(settings, diagnostics)
        val animation = animationSettings(settings, diagnostics)
        val behaviorSettings =
            behaviorSettings(settings, diagnostics).copy(
                herdEnabled = modules?.enabled("herd") != false,
                emotionsEnabled = modules?.enabled("emotions") != false,
            )
        val simulation = simulationSettings(settings, diagnostics)
        val feeding = feedingSettings(settings, diagnostics)
        val card = cardSettings(settings, diagnostics)
        val stations = stationSettings(settings, diagnostics)
        val db = dbSettings(settings, diagnostics)
        val params = HashMap<String, Map<String, RawNode>>()
        val merged = LinkedHashMap<String, MapNode>()
        val compilable = LinkedHashMap<String, MapNode>()
        parsed.forEach { (key, file) ->
            val before = diagnostics.size
            val (tree, abstract) =
                resolve(file, templates, patches, constants, params, diagnostics, batch.leaf) ?: return@forEach
            merged[key] = tree
            val broken = diagnostics.drop(before).any { it.severity == Severity.ERROR }
            if (!abstract && !broken) compilable[key] = tree
        }
        val tags = TagResolver(items, diagnostics).resolve(tagFiles(merged))
        val species = withTemplates(compiler.compile(compilable, diagnostics), templates, parsed)
        val policies = ProfileCompiler(modules, implementations, diagnostics)
        val profiles = policies.compile(compilable, species)
        val populations =
            HabitatCompiler(
                species,
                profiles,
                diagnostics,
                simulation.lod.simpleRadius,
            ).compile(compilable)
        val interactions = InteractionCompiler(items, profiles, diagnostics).compile(settings)
        val cosmetics = loadCosmetics(compilable, diagnostics, dataRoot?.let(::CosmeticTuning))
        val names = ModelNames(diagnostics, compilable)
        species.values.forEach(names::validate)
        cosmetics.values.forEach(names::validate)
        val matrix =
            if (publish) {
                emptyList()
            } else {
                val models = backend()
                policies.matrix(details.orEmpty()) + names.report(models, packId) +
                    cosmeticMatrix(species.values, cosmetics.values, models, diagnostics) +
                    profiles.values
                        .filter {
                            it.id != "legacy"
                        }.map { "profile ${it.id}: ${it.capabilities.sorted().joinToString()}" }
            }
        val behaviorContent = BehaviorSources(behaviorFiles(parsed), curves, constants, patches)
        val compiled = compileBehaviors(behaviorContent, species.values, compilable, params, diagnostics)
        batch.checkWords()
        val errors = diagnostics.any { it.severity == Severity.ERROR }
        val snapshot =
            if (publish && !errors) {
                edits?.save()
                batch.install()
                packs = batch.info
                revision++
                CoreSnapshot(
                    revision,
                    merged,
                    diagnostics.toList(),
                    curves,
                    activeSpecies(species),
                    flushPeriod,
                    animation,
                    compiled.species,
                    behaviorSettings,
                    simulation,
                    feeding,
                    tags = tags,
                    card,
                    stations,
                    compiled.stages,
                    db,
                    cosmetics,
                    devMode = devMode,
                    profiles = profiles,
                    interactions = interactions,
                    recallOnTravel = travel,
                    modelPackId = packId,
                    populations = populations,
                    moduleSettings =
                        settings?.let {
                            it.copy(
                                entries = it.entries.filterKeys(moduleSections::contains),
                            )
                        },
                ).also { published = it }
            } else {
                null
            }
        val report = finish(diagnostics, snapshot)
        val profileMatrix = details?.let { profileMatrix(profiles, merged, species, compiled) }.orEmpty()
        return LoadReport(report.diagnostics, snapshot, report.keysChecked, matrix, species, profileMatrix)
    }

    private fun activeSpecies(species: Map<NamespacedId, CompiledSpecies>): Map<NamespacedId, CompiledSpecies> =
        if (modules == null) species else species.mapValues { modules.active(it.value) }

    // The templates each species extends, the nearest first (R-COS-04); the last of `extends` wins.
    private fun withTemplates(
        species: Map<NamespacedId, CompiledSpecies>,
        templates: Map<String, MapNode>,
        parsed: Map<String, Parsed>,
    ): Map<NamespacedId, CompiledSpecies> {
        fun chain(
            name: String,
            tree: MapNode?,
            seen: MutableSet<String>,
        ): List<String> {
            val parents = tree?.get("extends") ?: return emptyList()
            return ((parents as? ListNode)?.items ?: listOf(parents))
                .filterIsInstance<ScalarNode>()
                .map { parent ->
                    val local = "${name.substringBefore(':')}:${parent.value}"
                    if (':' in name && local in templates) local else parent.value
                }.reversed()
                .filter { seen.add(it) }
                .flatMap { listOf(it) + chain(it, templates[it], seen) }
        }
        return species.mapValues { (id, spec) ->
            val tree = parsed["species/${id.contentId}"]?.root
            spec.copy(templates = chain(id.contentId, tree, linkedSetOf()))
        }
    }

    private fun compileBehaviors(
        content: BehaviorSources,
        species: Collection<CompiledSpecies>,
        trees: Map<String, MapNode>,
        params: Map<String, Map<String, RawNode>>,
        diagnostics: MutableList<Diagnostic>,
    ): CompiledBehaviors {
        val sections =
            species.mapNotNull { spec ->
                val key = "species/${spec.id.contentId}"
                (trees[key]?.get("behavior") as? MapNode)?.let {
                    SpeciesBehavior(
                        spec,
                        it,
                        params[key].orEmpty(),
                        spec.stages.associate { stage ->
                            stage.name to
                                stage.behaviorTemplates
                        },
                    )
                }
            }
        return behaviors?.compile(content, sections, diagnostics) ?: CompiledBehaviors(emptyMap())
    }

    private fun preparedSources(
        edits: ConfigFiles?,
        details: MutableList<String>?,
    ): List<ContentFile> =
        mergeSources(details).map { source ->
            val upgraded = edits?.plan(source) ?: source
            if (details == null) upgraded else source
        }

    private fun mergeSources(details: MutableList<String>?): List<ContentFile> {
        val byKey = LinkedHashMap<String, ContentFile>()
        // Kept as they are: ignored files to be reported, and every `curves.yml`, which merge curve by curve.
        val others = ArrayList<ContentFile>()
        sources.forEach { source ->
            source.files().forEach {
                val replaces = it.extension == "yml" && it.category.isNotEmpty()
                if (replaces) {
                    val replaced = byKey.put("${it.category}/${it.id}", it)
                    details?.addAll(replacements(replaced, it))
                } else {
                    others += it
                }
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
            parse(listOf(file), diagnostics).values.forEach {
                val prefix = file.id.substringBefore(':', "")
                val named = readCurves(it.root, diagnostics)
                result += if (prefix.isEmpty()) named else named.mapKeys { (key, _) -> "$prefix:$key" }
            }
        }
        return result
    }

    private class Parsed(
        val file: ContentFile,
        val root: MapNode,
    )

    private fun behaviorFiles(parsed: Map<String, Parsed>): Map<String, MapNode> =
        parsed.values.filter { it.file.category == "behaviors" }.associate { it.file.id to it.root }

    private fun tagFiles(merged: Map<String, MapNode>): Map<String, MapNode> =
        merged.filterKeys { it.startsWith("tags/") }.mapKeys { it.key.removePrefix("tags/") }

    private fun validId(
        file: ContentFile,
        root: MapNode,
        diagnostics: MutableList<Diagnostic>,
    ): Boolean {
        val pack = file.id.substringBefore(':').takeIf { file.origin == FileOrigin.PACK && ':' in file.id }
        if (file.category != "species" && (pack == null || file.category.isEmpty())) return true
        val local = if (pack == null) file.id else file.id.substringAfter(':')
        return IdResolver.resolve("$local.yml", root, pack, diagnostics) != null
    }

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
                    if (!validId(file, root, diagnostics)) return@forEach
                    val content =
                        if (file.category in TEMPLATED) {
                            migrateSpecies(root)
                        } else {
                            root.copy(entries = root.entries - VERSION)
                        }
                    result["${file.category}/${file.id}"] = Parsed(file, content)
                }

                loaded.diagnostics.isNotEmpty() -> {
                    // The syntax error is reported already.
                }

                file.category == "profiles" || file.category == "populations" -> {
                    diagnostics +=
                        Diagnostic(
                            DiagnosticCode.WRONG_VALUE,
                            "${file.category} files must be mappings",
                            SourcePos(file.path, 1, 1),
                        )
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

    /** The merged tree of a file and whether it is abstract; null when it cannot be merged. */
    private fun resolve(
        parsed: Parsed,
        templates: Map<String, MapNode>,
        patches: PatchApplier,
        constants: Map<String, RawNode>,
        params: MutableMap<String, Map<String, RawNode>>,
        diagnostics: MutableList<Diagnostic>,
        leaf: String,
    ): Pair<MapNode, Boolean>? {
        val category = parsed.file.category
        val id = parsed.file.id
        if (category in TEMPLATED) {
            return merge(parsed, templates, patches, constants, params, diagnostics, leaf)
        }
        val layers = patches.apply(category, id, parsed.root)
        val sink = DiagnosticSink()
        val tree = if (layers.size == 1) parsed.root else LayerStack.merge(layers, sink, GAME_VALUES, MergeRules())
        diagnostics += sink.diagnostics
        val checked = category == "cosmetics" || category == "animations" || category == "populations"
        return (if (checked) validate(tree, diagnostics, category) else tree) to false
    }

    private fun merge(
        parsed: Parsed,
        templates: Map<String, MapNode>,
        patches: PatchApplier,
        constants: Map<String, RawNode>,
        params: MutableMap<String, Map<String, RawNode>>,
        diagnostics: MutableList<Diagnostic>,
        leaf: String,
    ): Pair<MapNode, Boolean>? {
        val category = parsed.file.category
        val id = parsed.file.id
        val resolver = TemplateResolver(mapOf("templates" to templates), constants, patches, GAME_VALUES)
        val sink = DiagnosticSink()
        val local = id.substringAfter(':')
        val name = if (category == "species") id.removeSuffix(local) + leaf + local else id
        val resolved = resolver.resolve("templates", name, parsed.root, sink)
        if (resolved == null) {
            diagnostics += sink.diagnostics
            return null
        }
        params["$category/$id"] = resolved.params
        // The sections are those of a species: a template or an abstract species is only a part of one.
        val merged = LayerStack.merge(resolved.layers, sink, GAME_VALUES, MergeRules())
        diagnostics += sink.diagnostics
        val concrete = category == "species" && !resolved.abstract
        if (concrete) {
            (merged["riding"] as? MapNode)?.get("seats")?.let {
                val message = "riding.seats is ignored; seat# bones set capacity and Paper positions passengers"
                diagnostics += Diagnostic(DiagnosticCode.UNUSED_PARAM, message, it.pos)
            }
        }
        return (if (concrete) validate(merged, diagnostics) else merged) to resolved.abstract
    }

    private fun mergedSettings(
        diagnostics: MutableList<Diagnostic>,
        edits: ConfigFiles?,
        details: MutableList<String>?,
    ): MapNode? {
        val defaults = settings(diagnostics, edits)
        return modules?.settings(defaults, diagnostics, details) ?: defaults
    }

    /** The tree of `config.yml`; a broken config is a diagnostic like any other. */
    private fun settings(
        diagnostics: MutableList<Diagnostic>,
        edits: ConfigFiles?,
    ): MapNode? {
        val text =
            try {
                config()?.also { edits?.plan(ContentFile("", "config", it, FileOrigin.SERVER)) }
            } catch (e: IOException) {
                diagnostics +=
                    Diagnostic(
                        DiagnosticCode.YAML_SYNTAX,
                        "cannot read config.yml: ${e.message}",
                        SourcePos("config.yml", 1, 1),
                    )
                null
            } ?: return null
        val loaded = YamlLoader.load("config.yml", text)
        diagnostics += loaded.diagnostics
        if (loaded.root != null && loaded.root !is MapNode) {
            diagnostics +=
                Diagnostic(DiagnosticCode.YAML_SYNTAX, "config.yml must be a mapping", SourcePos("config.yml", 1, 1))
        }
        return loaded.root as? MapNode
    }

    private fun validate(
        tree: MapNode,
        diagnostics: MutableList<Diagnostic>,
        category: String = "species",
    ): MapNode =
        if (schemas.section(category) == null) {
            tree
        } else {
            val sink = DiagnosticSink()
            val checked = SchemaValidator(schemas, sink).validate(category, tree)
            diagnostics += sink.diagnostics
            checked
        }

    private fun finish(
        diagnostics: List<Diagnostic>,
        snapshot: CoreSnapshot?,
    ): LoadReport {
        format(diagnostics, AnsiStyle).forEach(log)
        return LoadReport(diagnostics, snapshot, schemas.section("species") != null)
    }

    private companion object {
        // A behavior file is resolved by the behavior compiler, which has its own template registry.
        private val TEMPLATED: Set<String> = setOf("species", "templates")
    }
}

private fun replacements(
    bundled: ContentFile?,
    file: ContentFile,
): List<String> {
    if (bundled?.origin != FileOrigin.BUILTIN || file.origin != FileOrigin.SERVER) return emptyList()

    fun keys(source: ContentFile) = mapping(source.path, source.text)?.let { flatten(it).keys }.orEmpty()
    return buildList {
        add("${file.path}: server file overrides bundled content")
        if (file.category == "lang") {
            val missing = keys(bundled) - keys(file)
            if (missing.isNotEmpty()) {
                add("${file.path}: compare content/${file.path} in the plugin jar and merge missing keys manually")
                missing.chunked(KEYS_PER_LINE).forEach { add("${file.path}: missing keys: ${it.joinToString()}") }
            }
        }
    }
}

private const val KEYS_PER_LINE = 8

private fun flag(
    node: dev.roxandi.manimals.engine.config.RawNode?,
    name: String,
    diagnostics: MutableList<Diagnostic>,
): Boolean {
    if (node == null) return false
    return if (node is ScalarNode && node.type == ScalarType.BOOL) {
        node.value.toBoolean()
    } else {
        diagnostics.wrongValue(node, "$name must be true or false")
        false
    }
}

internal val NamespacedId.contentId: String get() = if (namespace == NamespacedId.DEFAULT_NAMESPACE) path else value

private fun flushPeriod(
    settings: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): Long {
    val node = (settings?.get("storage") as? MapNode)?.get("flush") ?: return DEFAULT_FLUSH_PERIOD
    val ticks = ValueParser(diagnostics).duration(node)?.ticks
    if (ticks == 0L) {
        diagnostics += Diagnostic(DiagnosticCode.WRONG_VALUE, "storage.flush must be longer than 0", node.pos)
    }
    return ticks?.takeIf { it > 0 } ?: DEFAULT_FLUSH_PERIOD
}

/** A key that is absent or wrong keeps its default; a wrong one is an error. */
private fun animationSettings(
    settings: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): AnimationSettings {
    val section = settings?.get("animation") as? MapNode ?: return AnimationSettings()
    val values = ValueParser(diagnostics)
    val defaults = AnimationSettings()

    val every =
        (section["idle_variants"] as? MapNode)?.get("every")?.let { node ->
            val range = values.durationRange(node)
            val usable = range != null && range.from.ticks > 0 && range.to.ticks < Int.MAX_VALUE
            if (range != null && !usable) {
                diagnostics.wrongValue(node, "animation.idle_variants.every must be longer than 0")
            }
            range?.takeIf { usable }
        }
    return AnimationSettings(
        walkSpeed = speed(section, "walk_speed", diagnostics) ?: defaults.walkSpeed,
        runSpeed = speed(section, "run_speed", diagnostics) ?: defaults.runSpeed,
        idleVariantsEvery = every ?: defaults.idleVariantsEvery,
        timeout = section["anim_timeout"]?.let { values.duration(it) } ?: defaults.timeout,
    )
}

private fun speed(
    section: MapNode,
    key: String,
    diagnostics: MutableList<Diagnostic>,
): Double? {
    val node = section[key] ?: return null
    val speed = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
    if (speed == null) diagnostics.wrongValue(node, "animation.$key is a speed in blocks per second")
    return speed
}

private fun MutableList<Diagnostic>.wrongValue(
    node: RawNode,
    message: String,
) {
    add(Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos))
}

private fun ignored(
    file: ContentFile,
    message: String,
) = Diagnostic(DiagnosticCode.IGNORED_FILE, message, SourcePos(file.path, 1, 1))
