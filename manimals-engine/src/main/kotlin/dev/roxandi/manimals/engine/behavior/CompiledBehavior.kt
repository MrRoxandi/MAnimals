package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Rate
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.expr.CompiledExpr
import dev.roxandi.quill.core.SourcePos

/**
 * The compiled behavior of one species: an immutable statechart with parallel regions (R-BHV-01 … R-BHV-04).
 * State paths are `region/state/…` and are the keys of [states]; a transition names its target the same way.
 */
class CompiledBehavior(
    val id: String,
    val regions: List<Region>,
    val states: Map<String, State>,
    val vars: Map<String, VarDecl>,
    val triggers: List<Reaction>,
    val placeholders: Set<String> = emptySet(),
) {
    fun region(name: String): Region? = regions.firstOrNull { it.name == name }

    fun state(path: String): State? = states[path]

    /** Host subscriptions include empty reactions; handler coverage requires an action or a transition. */
    @JvmOverloads
    fun events(includeEmptyReactions: Boolean = true): List<Call> {
        val transitions =
            regions.flatMap { it.transitions + it.interrupts } +
                states.values.flatMap { it.transitions + it.interrupts }
        return transitions.mapNotNull { (it.trigger as? Trigger.On)?.event } +
            triggers.mapNotNull { if (includeEmptyReactions || it.actions.isNotEmpty()) it.event else null }
    }
}

/** One parallel region. [transitions] and [interrupts] belong to the whole region and apply from any of its states. */
data class Region(
    val name: String,
    val states: List<State>,
    val initial: State,
    val transitions: List<Transition>,
    val interrupts: List<Transition>,
)

/** One state of the automaton. A state with [children] is composite and enters [initial] (R-BHV-04). */
data class State(
    val name: String,
    val path: String,
    val source: SourcePos,
    val parentPath: String?,
    val children: List<State>,
    val initial: State?,
    val animation: String?,
    /** Animations of the idle state that `idle_variants` added (R-BHV-22). */
    val animationVariants: List<String>,
    val enterAnim: String?,
    val exitAnim: String?,
    val posture: String?,
    val minTime: Ticks?,
    val maxTime: Ticks?,
    val cooldown: Ticks?,
    val tags: Set<String>,
    val blocks: Set<String>,
    val history: History?,
    val final: Boolean,
    /** A hole of a template that nothing filled: the behavior does not compile (R-BHV-18). */
    val abstract: Boolean,
    /** A state on Kotlin, `class:` (R-BHV-19); it is checked against the registry of states. */
    val classId: String?,
    val goal: Call?,
    val choose: Choose?,
    val onEnter: List<Action>,
    val onExit: List<Action>,
    val onTick: List<TickActions>,
    val transitions: List<Transition>,
    val interrupts: List<Transition>,
    /** `params:` of a `class:` state, given to its code as written (R-BHV-19). */
    val params: Map<String, String> = emptyMap(),
)

enum class History { SHALLOW, DEEP }

/** Utility choice of the next state (R-BHV-12). Defaults and units are the ones of the rule. */
class Choose(
    val inertia: Double,
    val noise: Double,
    val threshold: Double,
    val every: Ticks,
    val options: List<Option>,
    val source: SourcePos,
)

/** One candidate of [Choose]: [target] is a state path. The score is a formula (R-EXP). */
class Option(
    val target: String,
    val score: CompiledExpr<Double>,
    val condition: CompiledExpr<Boolean>?,
    val source: SourcePos,
)

/**
 * A transition: at most one trigger, an optional guard and chance, and the actions of `do:` (R-BHV-06/07).
 * [target] is a state path; when [history] is true it is the composite state whose remembered path to restore
 * (R-BHV-09, R-BHV-11).
 */
data class Transition(
    val trigger: Trigger,
    val target: String,
    val history: Boolean,
    val guard: CompiledExpr<Boolean>?,
    val chance: Double?,
    val priority: Int,
    val actions: List<Action>,
    val source: SourcePos,
)

sealed interface Trigger {
    /** An event of the event registry; [Call.name] keeps the base word, as in `signal` (R-BHV-14/15). */
    data class On(
        val event: Call,
    ) : Trigger

    /** `when:` is true by a rising edge (R-BHV-06). */
    data class When(
        val condition: CompiledExpr<Boolean>,
    ) : Trigger

    /** `after:`, a random value of the range picked at entry (R-BHV-06). */
    data class After(
        val ticks: ValueRange<Ticks>,
    ) : Trigger

    /** The nested automaton reached a `final` state (R-BHV-06). */
    data object Done : Trigger
}

/** A word with its arguments, checked against the schema of its registry and ready for the runtime. */
class Call(
    val name: String,
    val args: Map<String, Any>,
    val source: SourcePos,
)

/**
 * One action of an action list (DSL §6). Without [targeter] it applies to the animal itself. A flow (`sequence`,
 * `random`, `chance`, `repeat`, `if`) has [branches]: one of them is picked by weight and run. [otherwise] runs when
 * [condition] is false, the `else` of an `if`.
 */
class Action(
    val mechanic: Call,
    val targeter: Call?,
    val condition: CompiledExpr<Boolean>?,
    val delay: Ticks?,
    val source: SourcePos,
    val branches: List<Branch> = emptyList(),
    val otherwise: List<Action> = emptyList(),
) {
    /** The same action [extra] ticks later. */
    fun later(extra: Long): Action {
        if (extra == 0L) return this
        return Action(mechanic, targeter, condition, Ticks((delay?.ticks ?: 0) + extra), source, branches, otherwise)
    }
}

class Branch(
    val weight: Double,
    val actions: List<Action>,
)

class TickActions(
    val every: Ticks,
    val actions: List<Action>,
)

/** A reaction of `triggers:`: it does not change a state (DSL §8). */
class Reaction(
    val event: Call,
    val guard: CompiledExpr<Boolean>?,
    val actions: List<Action>,
    val source: SourcePos,
)

enum class VarType { INT, DOUBLE, BOOL, STRING, DURATION, LOCATION, ENTITY }

/** A typed variable of the animal (R-BHV-16). */
class VarDecl(
    val name: String,
    val type: VarType,
    val initial: Any?,
    val decay: Rate?,
    val ttl: Ticks?,
    val source: SourcePos,
)
