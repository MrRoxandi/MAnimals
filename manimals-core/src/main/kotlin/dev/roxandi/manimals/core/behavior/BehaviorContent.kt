package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.content.contentId
import dev.roxandi.manimals.engine.behavior.BehaviorCompiler
import dev.roxandi.manimals.engine.behavior.BehaviorRegistries
import dev.roxandi.manimals.engine.behavior.CompiledBehavior
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.expr.Curve
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.manimals.engine.expr.FunctionRegistry
import dev.roxandi.manimals.engine.time.GameClock
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.PatchApplier
import dev.roxandi.quill.core.RawNode
import java.util.concurrent.ConcurrentHashMap

/** What one load gives the behavior compiler. */
public class BehaviorSources(
    /** The `behaviors/` files by id. */
    public val files: Map<String, MapNode>,
    public val curves: Map<String, Curve>,
    public val constants: Map<String, RawNode>,
    public val patches: PatchApplier,
)

/** One compiled species, the `behavior` section of its tree and its parameters. */
public class SpeciesBehavior(
    public val species: CompiledSpecies,
    public val section: MapNode,
    public val params: Map<String, RawNode>,
    /** The behavior templates each stage of the species adds, by stage name (P3-01). */
    public val stages: Map<String, List<String>> = emptyMap(),
)

/**
 * Everything one load compiles for the behaviors: the graph of a species and, for every stage that changes it with
 * `add_templates`, a graph of its own (P3-01).
 */
public class CompiledBehaviors(
    public val species: Map<NamespacedId, CompiledBehavior>,
    public val stages: Map<NamespacedId, Map<String, CompiledBehavior>> = emptyMap(),
)

/**
 * Compiles the behavior of every species. [animations] are those of the model of a species, or null when they are not
 * known; the `animations:` names of the species count as present.
 */
public class BehaviorContent(
    /** The words; they add to the given set those used that do nothing yet, and know which plugins are there. */
    private val registries: (MutableSet<String>, (String) -> Boolean) -> BehaviorRegistries,
    private val clock: GameClock,
    private val hasPlugin: (String) -> Boolean,
    private val animations: (CompiledSpecies) -> Set<String>?,
    /** The names of the needs a species may ask for with `need(x)` (R-EXP-04), or null to check none. */
    private val needs: (() -> Collection<String>)? = null,
    private val log: (String) -> Unit,
) {
    // An expression that fails for one animal fails for the next one too; one line is enough.
    private val warned = ConcurrentHashMap.newKeySet<String>()

    public fun compile(
        sources: BehaviorSources,
        species: List<SpeciesBehavior>,
        diagnostics: MutableList<Diagnostic>,
    ): CompiledBehaviors {
        warned.clear()
        val functions =
            FunctionRegistry(hasPlugin).also { registry ->
                // A misspelled need is an error of the file, not a condition that quietly never fires (R-EXP-04).
                needs?.let { names -> registry.vocabulary("need", names()) }
            }
        val expressions =
            ExpressionCompiler(functions, clock, sources.curves) {
                if (warned.add(it)) log("MAnimals: $it")
            }
        val inert = sortedSetOf<String>()
        val compiler =
            BehaviorCompiler(
                sources.files,
                registries(inert, hasPlugin),
                expressions,
                sources.patches,
                sources.constants,
            )
        val result = LinkedHashMap<NamespacedId, CompiledBehavior>()
        val stages = LinkedHashMap<NamespacedId, Map<String, CompiledBehavior>>()
        species.forEach { entry ->
            val own = ArrayList<Diagnostic>()
            val id = entry.species.id
            val known = known(entry.species)
            compiler.compile(id.contentId, entry.section, entry.params, known, own)?.let { result[id] = it }
            // A stage compiles the same section with its own templates; a mistake of a shared template is told once.
            val variants = LinkedHashMap<String, CompiledBehavior>()
            entry.stages.filterValues { it.isNotEmpty() }.forEach { (stage, templates) ->
                compiler.compile(id.contentId, entry.section, entry.params, known, own, templates)?.let {
                    variants[stage] = it
                }
            }
            if (variants.isNotEmpty()) stages[id] = variants
            diagnostics += own.filter { it !in diagnostics }
        }
        if (inert.isNotEmpty()) log("MAnimals: behaviors use words that do nothing yet: ${inert.joinToString()}")
        return CompiledBehaviors(result, stages)
    }

    private fun known(species: CompiledSpecies): Set<String>? =
        animations(species)?.let { model -> model + species.animations.filterKeys { it in model }.values }
}
