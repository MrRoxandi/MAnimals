package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.engine.behavior.BehaviorCompiler
import dev.roxandi.manimals.engine.behavior.BehaviorRegistries
import dev.roxandi.manimals.engine.behavior.CompiledBehavior
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.PatchApplier
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.expr.Curve
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.manimals.engine.expr.FunctionRegistry
import dev.roxandi.manimals.engine.time.GameClock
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
    ): Map<NamespacedId, CompiledBehavior> {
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
        species.forEach { entry ->
            val own = ArrayList<Diagnostic>()
            val id = entry.species.id
            compiler.compile(id.path, entry.section, entry.params, known(entry.species), own)?.let { result[id] = it }
            // A mistake of a shared template is told once.
            diagnostics += own.filter { it !in diagnostics }
        }
        if (inert.isNotEmpty()) log("MAnimals: behaviors use words that do nothing yet: ${inert.joinToString()}")
        return result
    }

    private fun known(species: CompiledSpecies): Set<String>? =
        animations(species)?.let { model -> model + species.animations.filterKeys { it in model }.values }
}
