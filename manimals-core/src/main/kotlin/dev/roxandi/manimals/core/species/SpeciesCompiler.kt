package dev.roxandi.manimals.core.species

import dev.roxandi.manimals.api.AgingSpec
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledBreed
import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.CosmeticSlotSpec
import dev.roxandi.manimals.api.DropSpec
import dev.roxandi.manimals.api.DropTable
import dev.roxandi.manimals.api.FlightSpec
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.GrowthSpec
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.NeedSpec
import dev.roxandi.manimals.api.ProductSpec
import dev.roxandi.manimals.api.RidingSpec
import dev.roxandi.manimals.api.StageAppearance
import dev.roxandi.manimals.api.StageSpec
import dev.roxandi.manimals.api.TraitSpec
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.api.providers.Seasons
import dev.roxandi.manimals.core.content.ContentCompiler
import dev.roxandi.manimals.core.content.renders
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.GAME_VALUES
import dev.roxandi.manimals.engine.config.ProvidedId
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.perTick
import dev.roxandi.manimals.engine.expr.REALISTIC_SEASONS
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.LayerStack
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SchemaValidator
import dev.roxandi.quill.core.Severity
import dev.roxandi.quill.core.SourcePos
import org.bukkit.entity.EntityType
import org.bukkit.entity.Mob
import kotlin.math.roundToInt

private const val CARRIER = "carrier"

// The item providers whose plugin must be installed for the entries that name them (R-BRG-06).
private val PROVIDERS = mapOf("craftengine" to "CraftEngine", "roseloot" to "RoseLoot")

// Gene and breed names become keys of the saved data.
private val NAME = Regex("[a-z0-9_.-]+")

// A need is a satisfaction from 0 to 100.
private const val MAX_SATISFACTION = 100.0

/**
 * Builds [CompiledSpecies] from merged `species/` trees and the `breeds/<species>/<breed>.yml` files. The trees have
 * passed the species schema, so only what a schema cannot say is checked here. A species with an error is left out;
 * the error keeps the whole content from being published anyway.
 */
public class SpeciesCompiler(
    /** Whether a plugin is installed; without RealisticSeasons the season multipliers are ignored (R-BRG-02). */
    private val hasPlugin: (String) -> Boolean = { true },
) : ContentCompiler {
    private val breedSchema = breedFileSchema()

    public override fun compile(
        files: Map<String, MapNode>,
        diagnostics: MutableList<Diagnostic>,
    ): Map<NamespacedId, CompiledSpecies> {
        val breedFiles = LinkedHashMap<String, MutableMap<String, MapNode>>()
        files.filterKeys { it.startsWith("breeds/") }.forEach { (key, tree) ->
            val path = key.removePrefix("breeds/")
            val species = path.substringBeforeLast('/', "")
            if (species.isNotEmpty() && "species/$species" in files) {
                val sink = DiagnosticSink()
                val checked = SchemaValidator(breedSchema, sink).validate("breed", tree)
                diagnostics += sink.diagnostics
                breedFiles.getOrPut(species) { LinkedHashMap() }[path.substringAfterLast('/')] =
                    MapNode(checked.entries - "id", checked.pos)
            } else if (diagnostics.none { it.severity == Severity.ERROR }) {
                // After an error the species may be missing only because it is broken.
                val message = "not read: a breed file is breeds/<species>/<breed>.yml of an existing species"
                diagnostics += Diagnostic(DiagnosticCode.IGNORED_FILE, message, SourcePos("$key.yml", 1, 1))
            }
        }
        val result = LinkedHashMap<NamespacedId, CompiledSpecies>()
        val profiles = compileProfiles(files, diagnostics)
        files.filterKeys { it.startsWith("species/") }.forEach { (key, tree) ->
            val path = key.removePrefix("species/")
            val before = diagnostics.size
            val species = SpeciesBuilder(path, tree, diagnostics, hasPlugin, files).build(breedFiles[path].orEmpty())
            val failed = diagnostics.drop(before).any { it.severity == Severity.ERROR }
            if (species != null && !failed) {
                val profile = (tree["model"] as? MapNode)?.text("profile")?.let { profileId(path, it, profiles) }
                if (profile != null &&
                    profile !in profiles
                ) {
                    diagnostics.wrong(tree, "unknown animation profile $profile")
                }
                result[species.id] = species.copy(profile = profiles[profile])
            }
        }
        return result
    }
}

@Suppress("TooManyFunctions")
private class SpeciesBuilder(
    private val path: String,
    private val tree: MapNode,
    private val diagnostics: MutableList<Diagnostic>,
    private val hasPlugin: (String) -> Boolean = { true },
    private val files: Map<String, MapNode>,
) {
    private val values = ValueParser(diagnostics)

    fun build(breedFiles: Map<String, MapNode>): CompiledSpecies? {
        val body = tree["body"] as MapNode
        val spec = body(body) ?: return null
        val model = tree["model"] as MapNode?
        val animations = model?.get("animations") as MapNode?
        val genes = genes()
        return CompiledSpecies(
            id = NamespacedId.parse(path) ?: NamespacedId.of(path),
            name = tree.text("name"),
            body = spec,
            movement = MovementClass.valueOf(checkNotNull(body.text("movement")).uppercase()),
            stages = stages(model?.get("stages") as MapNode?),
            modules = modules(),
            animations = texts(animations, skip = "fallback"),
            animationFallback = texts(animations?.get("fallback") as? MapNode),
            tags = strings(tree["tags"]).map { it.removePrefix("#") }.toSet(),
            predatorOf = prey(),
            genes = genes,
            personality = personality(),
            needs = needs(),
            breeds = breeds(genes, breedFiles),
            cosmeticSlots = slots(),
            maxAttached = tree.int("max_attached"),
            removedGoals = removedGoals(body["remove_goals"] as ListNode?, diagnostics),
            drops = drops(),
            deathLoot = deathLoot(),
            products = products(),
            growth = growth(),
            aging = aging(),
            traits = traits(),
            reproduction = reproductionSpec(tree, diagnostics),
            hybrids = hybridSpecs(tree["hybrids"] as? MapNode, diagnostics),
            sterile = tree.text("sterile") == "true",
            imprinting = "imprinting" in strings(tree["taming"]),
            taming = strings(tree["taming"]).toSet(),
            skins = skins(),
            variants = variants(tree, path),
            defaultSkin = (tree["skins"] as? MapNode)?.text("default"),
            ownerBound = (tree["skins"] as? MapNode)?.text("owner_bound") == "true",
            riding = riding(),
            diseases = compileDiseases(tree["diseases"] as? MapNode, diagnostics),
        )
    }

    private fun body(body: MapNode): BodySpec? {
        val type = body["type"] as ScalarNode
        val carrier = type.value == CARRIER
        val spec = if (carrier) carrier(body["hitbox"] as MapNode?) else vanilla(type.value)
        if (spec == null && carrier) {
            diagnostics.wrong(body, "a carrier body needs a hitbox with a positive width and height")
        } else if (spec == null) {
            diagnostics.wrong(type, "body type must be $CARRIER or a mob such as HORSE")
        }
        return spec
    }

    private fun stages(stages: MapNode?): List<StageSpec> {
        // R-BHV: a stage adds behavior templates on top of the ones of the species.
        val stageSections = tree["stages"] as? MapNode
        val names = stages?.entries.orEmpty().keys
        stageSections?.entries.orEmpty().forEach { (name, entry) ->
            if (name !in names) {
                diagnostics.wrong(entry.key, "stages.$name is not a stage of model.stages, so its behavior is unused")
            }
        }
        return stages?.entries.orEmpty().map { (name, entry) ->
            val stage = entry.value as MapNode
            val behavior = (stageSections?.get(name) as? MapNode)?.get("behavior") as? MapNode
            StageSpec(
                name = name,
                model = stage.text("model"),
                item = stage.text("item"),
                scale = scale(stage["scale"] as? ScalarNode, 1.0),
                duration = stage["duration"]?.let { values.duration(it) }?.ticks,
                rideable = stage.text("rideable")?.toBoolean(),
                textures = stage.text("textures"),
                roles = texts(stage["roles"] as? MapNode),
                fallback = texts(stage["fallback"] as? MapNode),
                behaviorTemplates = strings(behavior?.get("add_templates")),
            )
        }
    }

    // A scale of zero or less would draw nothing.
    private fun scale(
        node: ScalarNode?,
        fallback: Double,
    ): Double {
        val value = node?.value?.toDouble() ?: return fallback
        if (value <= 0) diagnostics.wrong(node, "a scale is a number greater than zero")
        return if (value > 0) value else fallback
    }

    private fun growth(): GrowthSpec {
        val section = tree["growth"] as? MapNode ?: return GrowthSpec()
        return GrowthSpec(
            feedBonus = section["feed_bonus"]?.let { values.duration(it) }?.ticks,
            maxBonusPerDay = section["max_bonus_per_day"]?.let { values.duration(it) }?.ticks ?: 0,
        )
    }

    private fun aging(): AgingSpec {
        val section = tree["aging"] as? MapNode ?: return AgingSpec()
        return AgingSpec(
            productivity = share(section, "productivity"),
            speed = share(section, "speed"),
            fertility = share(section, "fertility"),
            deathWindow = section["death_window"]?.let { values.duration(it) }?.ticks,
        )
    }

    // A share of a value at the `old` stage: 1 keeps it, 0 takes it away.
    private fun share(
        section: MapNode,
        key: String,
    ): Double {
        val node = section[key] as? ScalarNode
        val value = node?.value?.toDoubleOrNull()?.takeIf { it >= 0 }
        if (node != null && value == null) diagnostics.wrong(node, "aging.$key is a share that is not negative")
        return value ?: 1.0
    }

    private fun prey(): Set<NamespacedId> =
        (tree["predator_of"] as? ListNode)
            ?.items
            .orEmpty()
            .mapNotNull { node ->
                val text = (node as? ScalarNode)?.value ?: return@mapNotNull null
                NamespacedId
                    .parse(if (':' in text) text else "${NamespacedId.DEFAULT_NAMESPACE}:$text")
                    .also { if (it == null) diagnostics.wrong(node, "not a prey species id") }
            }.toSet()

    private fun modules(): List<NamespacedId> =
        (tree["modules"] as ListNode?)?.items.orEmpty().mapNotNull { node ->
            val text = (node as ScalarNode).value
            val full = if (':' in text) text else "${NamespacedId.DEFAULT_NAMESPACE}:$text"
            NamespacedId.parse(full).also { if (it == null) diagnostics.wrong(node, "not a module id") }
        }

    private fun genes(): Map<String, GeneSpec> {
        val result = LinkedHashMap<String, GeneSpec>()
        (tree["genes"] as MapNode?)?.entries.orEmpty().forEach { (name, entry) ->
            val gene = entry.value as MapNode
            if (!NAME.matches(name)) {
                diagnostics.wrong(entry.key, "a gene name uses only a-z, 0-9, _, - and .")
            } else {
                val spec = if (gene["alleles"] != null) alleles(gene) else range(gene)
                if (spec != null) result[name] = spec
            }
        }
        return result
    }

    // R-GEN-04: a trait and the chance of it at birth; the other keys describe what it does (v0.4).
    private fun traits(): Map<String, TraitSpec> {
        val result = LinkedHashMap<String, TraitSpec>()
        (tree["traits"] as MapNode?)?.entries.orEmpty().forEach { (name, entry) ->
            val section = entry.value as MapNode
            val chance = section["chance"]?.let { values.chance(it) }
            if (!NAME.matches(name)) {
                diagnostics.wrong(entry.key, "a trait name uses only a-z, 0-9, _, - and .")
            } else if (chance != null) {
                val cost = section.text("cost")?.toDoubleOrNull() ?: 0.0
                if (!cost.isFinite() || cost < 0) diagnostics.wrong(entry.key, "trait cost must be non-negative")
                result[name] =
                    TraitSpec(
                        name,
                        chance,
                        section.text("active") == "true",
                        cost,
                        section["cooldown"]?.let { values.duration(it) }?.ticks ?: 0L,
                        section.text("controller"),
                    )
            }
        }
        return result
    }

    private fun personality(): Map<String, Double> {
        val result = LinkedHashMap<String, Double>()
        (tree["personality"] as MapNode?)?.entries.orEmpty().forEach { (name, entry) ->
            val value = (entry.value as? ScalarNode)?.value?.toDoubleOrNull()
            if (!NAME.matches(name)) {
                diagnostics.wrong(entry.key, "a character axis uses only a-z, 0-9, _, - and .")
            } else if (value != null && value in 0.0..1.0) {
                result[name] = value
            } else {
                diagnostics.wrong(entry.value, "a character mean is a number from 0 to 1")
            }
        }
        return result
    }

    @Suppress("CyclomaticComplexMethod")
    private fun needs(): Map<NamespacedId, NeedSpec> {
        val result = LinkedHashMap<NamespacedId, NeedSpec>()
        (tree["needs"] as MapNode?)?.entries.orEmpty().forEach { (name, entry) ->
            val id = NamespacedId.parse(if (':' in name) name else "${NamespacedId.DEFAULT_NAMESPACE}:$name")
            val section = entry.value as? MapNode
            if (id == null) {
                diagnostics.wrong(entry.key, "a need name uses only a-z, 0-9, _, - and .")
                return@forEach
            }
            if (section == null) {
                diagnostics.wrong(entry.value, "a need takes decay, and low and critical")
                return@forEach
            }
            val decay = section["decay"]?.let { values.rate(it) }
            if (section["decay"] != null && decay == null) return@forEach
            val favorite =
                section["favorite"]?.let { node ->
                    val ration = (node as? ScalarNode)?.value
                    if (ration != null && files["tags/diet"]?.get(ration) != null) {
                        ration
                    } else {
                        values.providedId(node)?.let { "${it.provider}:${it.id}" } ?: return@forEach
                    }
                }
            val low = threshold(section, "low", NeedSpec.DEFAULT_LOW)
            val critical = threshold(section, "critical", NeedSpec.DEFAULT_CRITICAL)
            if (low != null && critical != null && critical >= low) {
                diagnostics.wrong(section, "needs.$name: critical must be lower than low")
            } else if (low != null && critical != null) {
                result[id] =
                    NeedSpec(
                        decay?.perTick,
                        low,
                        critical,
                        diet = ration(section),
                        favorite = favorite,
                        seasons = seasons(section, name),
                    )
            }
        }
        return result
    }

    /**
     * R-BRG-02: the `seasons` multipliers of a need. Without RealisticSeasons the field is ignored with `MA-CFG-031`
     * and the species still loads; there is no calendar of MAnimals itself.
     */
    private fun seasons(
        section: MapNode,
        need: String,
    ): Map<String, Double> {
        val node = section["seasons"] as? MapNode ?: return emptyMap()
        return if (!hasPlugin(REALISTIC_SEASONS)) {
            diagnostics +=
                Diagnostic(
                    DiagnosticCode.NO_SEASONS,
                    "needs.$need.seasons is ignored: the plugin $REALISTIC_SEASONS is not installed",
                    node.pos,
                )
            emptyMap()
        } else {
            readSeasons(node, need)
        }
    }

    // Every name is one of `Seasons` and every multiplier is a number from 0.
    private fun readSeasons(
        node: MapNode,
        need: String,
    ): Map<String, Double> {
        val result = LinkedHashMap<String, Double>()
        node.entries.forEach { (name, entry) ->
            val value = (entry.value as? ScalarNode)?.value?.toDoubleOrNull()
            when {
                name !in Seasons.ALL -> {
                    diagnostics.wrong(entry.key, "a season is one of ${Seasons.ALL.joinToString()}")
                }

                value == null || value < 0 || !value.isFinite() -> {
                    diagnostics.wrong(entry.value, "needs.$need.seasons.$name is a multiplier from 0")
                }

                else -> {
                    result[name] = value
                }
            }
        }
        return result
    }

    private fun threshold(
        section: MapNode,
        key: String,
        default: Double,
    ): Double? {
        val node = section[key] ?: return default
        val value = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it in 0.0..MAX_SATISFACTION }
        if (value == null) diagnostics.wrong(node, "needs.$key is a satisfaction from 0 to 100")
        return value
    }

    // R-PRD-01: the rations of a need are the names of `tags/diet.yml`.
    private fun ration(section: MapNode): List<String> =
        strings(section["diet"]).map { it.removePrefix("#") }.distinct()

    private fun alleles(gene: MapNode): GeneSpec.Alleles? {
        val alleles = strings(gene["alleles"])
        val order =
            gene
                .text("dominance")
                ?.split('>')
                ?.map { it.trim() }
                .orEmpty()
        val complete = order.size == alleles.size && order.toSet() == alleles.toSet()
        val distinct = alleles.isNotEmpty() && alleles.toSet().size == alleles.size
        val numeric = listOf("min", "max", "mutation").any { gene[it] != null }
        val valid = distinct && complete && !numeric
        if (!valid) {
            diagnostics.wrong(
                gene,
                "an allele gene takes distinct alleles and a dominance such as W > B that lists each",
            )
        }
        return if (valid) GeneSpec.Alleles(order) else null
    }

    private fun range(gene: MapNode): GeneSpec.Range? {
        val min = gene["min"] as ScalarNode?
        val max = gene["max"] as ScalarNode?
        val mutation = gene.text("mutation")?.toDouble() ?: 0.0
        val sd = gene.text("sd")?.toDouble() ?: 0.0
        val from = min?.let(::geneValue)
        val to = max?.let(::geneValue)
        val ordered = from != null && to != null && from <= to
        val duration = min?.isDuration() == true
        val valid = ordered && duration == max.isDuration() && mutation >= 0 && sd >= 0 && sd.isFinite()
        if (!valid) {
            val message =
                "a gene takes min and max of one kind with min <= max, a mutation that is not negative and a spread sd"
            diagnostics.wrong(gene, message)
        }
        return if (valid) GeneSpec.Range(checkNotNull(from), checkNotNull(to), mutation, duration, sd) else null
    }

    private fun geneValue(node: ScalarNode): Double? =
        if (node.isDuration()) values.duration(node)?.ticks?.toDouble() else node.value.toDoubleOrNull()

    private fun breeds(
        genes: Map<String, GeneSpec>,
        files: Map<String, MapNode>,
    ): Map<String, CompiledBreed> {
        val inline = LinkedHashMap<String, MapNode>()
        when (val node = tree["breeds"]) {
            is ListNode -> node.items.forEach { inline[(it as ScalarNode).value] = MapNode(emptyMap(), it.pos) }
            is MapNode -> node.entries.forEach { (name, entry) -> inline[name] = entry.value as MapNode }
            else -> Unit
        }
        return (inline.keys + files.keys).associateWith { name ->
            val layers = listOfNotNull(inline[name], files[name])
            val sink = DiagnosticSink()
            val breed = LayerStack.merge(layers, sink, GAME_VALUES)
            diagnostics += sink.diagnostics
            if (!NAME.matches(name)) diagnostics.wrong(breed, "a breed name uses only a-z, 0-9, _, - and .")
            CompiledBreed(
                id = name,
                name = breed.text("name"),
                geneMeans = means(genes, breed["genes"] as? MapNode),
                stages = looks(breed["model"] as? MapNode),
                animations = texts(animations(breed, "animations"), skip = "fallback"),
                animationFallback = texts(animations(breed, "animations")?.get("fallback") as? MapNode),
                controller = breed.text("controller"),
                variants = variants(breed, "$path/$name"),
                roles = texts(breed["roles"] as? MapNode),
            )
        }
    }

    // Q-250: a breed may change the model, the item and the scale of a stage of its species.
    private fun riding(): RidingSpec? {
        val section = tree["riding"] as? MapNode ?: return null

        fun table(key: String): Map<String, String> =
            (section[key] as? MapNode)
                ?.entries
                .orEmpty()
                .mapNotNull { (name, entry) ->
                    (entry.value as? ScalarNode)?.value?.let { name to it }
                }.toMap()
        val requires = section["requires"]
        return RidingSpec(
            flight = flight(section["flight"] as? MapNode),
            requires = ((requires as? ScalarNode)?.value?.let(::listOf) ?: strings(requires)).toSet(),
            gaits = RidingSpec.DEFAULT_GAITS + table("gaits").mapValues { it.value.toDoubleOrNull() ?: 0.0 },
            input = table("input"),
            controllers = table("controllers"),
            minTrust = section.text("min_trust")?.toDoubleOrNull() ?: RidingSpec.DEFAULT_MIN_TRUST,
            requireFlag = (tree["worldguard"] as? MapNode)?.text("require_flag"),
            dismountOnDamage = (tree["worldguard"] as? MapNode)?.text("dismount_on_damage") == "true",
        )
    }

    private fun flight(section: MapNode?): FlightSpec {
        val defaults = FlightSpec()
        if (section == null) return defaults
        val drain = section["stamina_drain"]?.let { values.rate(it)?.perTick } ?: defaults.staminaDrain
        if (drain < 0 || !drain.isFinite()) diagnostics.wrong(section, "stamina_drain must be non-negative")
        return defaults.copy(
            maxHeight = section.text("max_height")?.toIntOrNull() ?: defaults.maxHeight,
            staminaDrain = drain,
            glide = section.text("glide")?.toBooleanStrictOrNull() ?: defaults.glide,
            dive = section.text("dive")?.toBooleanStrictOrNull() ?: defaults.dive,
        )
    }

    private fun skins(): Map<String, CompiledSkin> {
        val section = tree["skins"] as? MapNode ?: return emptyMap()
        val found = LinkedHashMap<String, CompiledSkin>()
        when (val available = section["available"]) {
            is ListNode -> {
                strings(available).forEach { found[it] = CompiledSkin(it) }
            }

            is MapNode -> {
                available.entries.forEach { (id, entry) ->
                    val skin = entry.value as MapNode
                    found[id] =
                        CompiledSkin(
                            id,
                            skin.text("name"),
                            appearances(skin),
                            renders(skin["cosmetics"]),
                            breeds = strings(skin["breeds"]).toSet(),
                        )
                }
            }

            else -> {}
        }
        (section["rare"] as? MapNode)?.entries.orEmpty().forEach { (id, entry) ->
            val rare = entry.value as MapNode
            val chance = rare.text("chance")?.toDoubleOrNull()?.coerceIn(0.0, 1.0)
            val gene = rare.text("gene")
            found[id] =
                (found[id] ?: CompiledSkin(id)).copy(gene = gene, rarity = chance ?: if (gene == null) 0.0 else 1.0)
        }
        return found
    }

    private fun variants(
        owner: MapNode,
        folder: String,
    ): Map<String, CompiledSkin> {
        val inline = (owner["variants"] as? MapNode)?.entries.orEmpty()
        val external =
            files
                .filterKeys { it.substringBeforeLast('/') == "variants/$folder" }
                .mapKeys { it.key.substringAfterLast('/') }
        return (inline.keys + external.keys).associateWith { id ->
            val sink = DiagnosticSink()
            val file = external[id]?.let { SchemaValidator(breedFileSchema(), sink).validate("variant", it) }
            val node = LayerStack.merge(listOfNotNull(inline[id]?.value as? MapNode, file), sink, GAME_VALUES)
            diagnostics += sink.diagnostics
            val weight = node.text("weight")?.toDoubleOrNull() ?: 1.0
            if (!NAME.matches(id) || weight <= 0 ||
                !weight.isFinite()
            ) {
                diagnostics.wrong(node, "a variant needs a valid id and positive weight")
            }
            val gene = node.text("gene")
            if (gene != null &&
                !Regex("[a-z0-9_.-]+=[^=]+").matches(gene)
            ) {
                diagnostics.wrong(node, "expected gene=alleles")
            }
            CompiledSkin(id, node.text("name"), appearances(node), gene = gene, weight = weight)
        }
    }

    private fun appearances(node: MapNode): Map<String, StageAppearance> {
        val common = appearance(node)
        return if (common == StageAppearance()) looks(node) else looks(node) + ("*" to common)
    }

    private fun looks(model: MapNode?): Map<String, StageAppearance> =
        (model?.get("stages") as? MapNode)?.entries.orEmpty().mapValues { appearance(it.value.value as MapNode) }

    private fun appearance(look: MapNode): StageAppearance =
        StageAppearance(
            model = look.text("model"),
            textures = look.text("textures"),
            item = look.text("item"),
            scale = look["scale"]?.let { scale(it as? ScalarNode, 1.0) },
            roles = texts(look["roles"] as? MapNode),
            fallback = texts(look["fallback"] as? MapNode),
        )

    private fun animations(
        breed: MapNode,
        key: String,
    ): MapNode? = (breed["model"] as? MapNode)?.get(key) as? MapNode

    private fun means(
        genes: Map<String, GeneSpec>,
        node: MapNode?,
    ): Map<String, Double> {
        val result = LinkedHashMap<String, Double>()
        node?.entries.orEmpty().forEach { (name, entry) ->
            val mean = (entry.value as? MapNode)?.get("mean") as? ScalarNode ?: return@forEach
            val gene = genes[name] as? GeneSpec.Range
            val value = gene?.takeIf { it.isDuration == mean.isDuration() }?.let { geneValue(mean) }
            if (value != null && value >= gene.min && value <= gene.max) {
                result[name] = value
                // R-GEN-06: without a spread the wild roll stays uniform, so the mean would do nothing unseen.
                if (gene.sd <= 0) {
                    val message = "the breed mean of $name does nothing: the gene of the species sets no sd"
                    diagnostics += Diagnostic(DiagnosticCode.IGNORED_MEAN, message, mean.pos)
                }
            } else {
                diagnostics.wrong(
                    mean,
                    "a breed mean needs a numeric gene of the species and a value inside its bounds",
                )
            }
        }
        return result
    }

    private fun slots(): Map<String, CosmeticSlotSpec> =
        (tree["cosmetic_slots"] as MapNode?)?.entries.orEmpty().mapValues { (_, entry) ->
            val slot = entry.value as MapNode
            CosmeticSlotSpec(
                order = slot.int("order") ?: 0,
                bones = listOfNotNull(slot.text("bone")) + strings(slot["bones"]),
                max = slot.int("max") ?: 1,
            )
        }

    private fun drops(): DropTable {
        val section = tree["drops"] as? MapNode ?: return DropTable()
        val entries =
            (section["entries"] as? ListNode)?.items.orEmpty().mapNotNull { raw ->
                val entry = raw as? MapNode ?: return@mapNotNull null
                val item = entry["item"]?.let { providedId(it) } ?: return@mapNotNull null
                val amount = amount(entry, "drops.amount") ?: return@mapNotNull null
                val chance = entry["chance"]?.let { values.chance(it) } ?: 1.0
                DropSpec(
                    item = ItemRef(item.provider, item.id),
                    amount = amount,
                    chance = chance,
                    causes = strings(entry["causes"]).toSet(),
                )
            }
        val diseased = section["diseased_mult"]?.let { values.chance(it) } ?: 1.0
        return DropTable(entries, diseased)
    }

    private fun amount(
        entry: MapNode,
        what: String,
    ): IntRange? {
        val node = entry["amount"] ?: return 1..1
        return values.numberRange(node)?.let {
            val from = it.from.roundToInt()
            if (from >= 1) {
                from..it.to.roundToInt()
            } else {
                diagnostics.wrong(node, "$what is one item or more")
                null
            }
        }
    }

    private fun products(): Map<String, ProductSpec> =
        (tree["products"] as? MapNode)
            ?.entries
            .orEmpty()
            .mapNotNull { (key, entry) ->
                val section = entry.value as? MapNode ?: return@mapNotNull null
                val item = section["item"]?.let { providedId(it) } ?: return@mapNotNull null
                val amount = amount(section, "products.amount") ?: return@mapNotNull null
                val every = section["every"]?.let { values.duration(it) }?.ticks
                val tool = section["tool"]?.let { providedId(it) }
                key to
                    ProductSpec(
                        id = key,
                        item = ItemRef(item.provider, item.id),
                        amount = amount,
                        every = every,
                        tool = tool?.let { "${it.provider}:${it.id}" },
                        cooldown = section["cooldown"]?.let { values.duration(it) }?.ticks ?: 0L,
                        station = section.text("station"),
                        consumeTool = section.text("consume_tool")?.toBoolean() ?: false,
                    )
            }.toMap()

    private fun deathLoot(): ItemRef? = tree["death_loot"]?.let { providedId(it) }?.let { ItemRef(it.provider, it.id) }

    // An item of an absent plugin is off with a warning; the rest of the species still loads (R-BRG-06).
    @Suppress("ReturnCount")
    private fun providedId(node: RawNode): ProvidedId? {
        val id = values.providedId(node) ?: return null
        val plugin = PROVIDERS[id.provider] ?: return id
        if (hasPlugin(plugin)) return id
        diagnostics +=
            Diagnostic(
                DiagnosticCode.MISSING_PLUGIN,
                "the item provider ${id.provider} is not installed: the entry is skipped",
                node.pos,
            )
        return null
    }
}

private fun carrier(hitbox: MapNode?): BodySpec.Carrier? {
    val width = hitbox?.text("width")?.toDouble() ?: 0.0
    val height = hitbox?.text("height")?.toDouble() ?: 0.0
    return if (width > 0 && height > 0) BodySpec.Carrier(width, height) else null
}

private fun vanilla(type: String): BodySpec.Vanilla? =
    EntityType.entries
        .firstOrNull { it.name == type && it.isSpawnable && it.isMob() }
        ?.let { BodySpec.Vanilla(it) }

// Only a mob has the AI and the physics an animal needs; an armor stand is alive but is not one.
private fun EntityType.isMob(): Boolean = entityClass?.let(Mob::class.java::isAssignableFrom) == true

internal fun MutableList<Diagnostic>.wrong(
    node: RawNode,
    message: String,
) {
    this += Diagnostic(DiagnosticCode.WRONG_VALUE, message, node.pos)
}

internal fun MapNode.text(key: String): String? = (get(key) as? ScalarNode)?.value

// A whole number too big for an Int is as good as the biggest one.
private fun MapNode.int(key: String): Int? =
    text(key)?.toLong()?.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())?.toInt()

private fun ScalarNode.isDuration(): Boolean = type == ScalarType.STRING

internal fun strings(node: RawNode?): List<String> =
    (node as? ListNode)
        ?.items
        .orEmpty()
        .filterIsInstance<ScalarNode>()
        .map { it.value }

internal fun texts(
    node: MapNode?,
    skip: String? = null,
): Map<String, String> =
    node
        ?.entries
        .orEmpty()
        .filterKeys { it != skip }
        .mapNotNull { (name, entry) -> (entry.value as? ScalarNode)?.let { name to it.value } }
        .toMap()
