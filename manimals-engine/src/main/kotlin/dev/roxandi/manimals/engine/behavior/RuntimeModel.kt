package dev.roxandi.manimals.engine.behavior

/**
 * An event of the event registry (DSL §7) delivered to a [BehaviorRuntime]. `signal:panic` is [name] `signal`
 * with `name=panic`, as [ActionParser.event] builds it.
 */
data class BehaviorEvent(
    val name: String,
    val args: Map<String, Any> = emptyMap(),
)

/** Tracks a single delivery by identity. A time-sensitive event must not replay after an animation wait. */
class EventReceipt(
    val event: BehaviorEvent,
) {
    var handled: Boolean = false
        internal set
}

/**
 * What the host has to do after a tick: the engine itself never touches the world.
 * A [Action] of `signal` with a targeter is resolved by the host and sent as a [BehaviorEvent] to the receivers.
 */
sealed interface Intent {
    /** A mechanic and its targeter, as written in the config (DSL §6). A null targeter is `@self`. */
    data class Action(
        val call: Call,
        val targeter: Call?,
    ) : Intent

    /** An animation of a state, or ([once]) of its entry or exit, in the order of the transition. */
    data class Animation(
        val name: String,
        val once: Boolean = false,
    ) : Intent
}

/**
 * The boundary between the runtime and the animal. [value] is what an expression reads (ConditionContext);
 * the words `activity`, `mood`, `posture`, `state_time`, `var` and `has_tag` are served by the runtime itself.
 * [warn] is the log of the runtime: expressions that failed and regions stopped by the cycle guard (R-BHV-17).
 */
interface BehaviorHost {
    fun value(
        name: String,
        args: List<Any>,
    ): Any?

    fun warn(message: String)

    /** The ticks a transition waits for the exit animation [name], at most `anim_timeout`. */
    fun animationWait(name: String): Long = 0
}

/** One active state of a region in a [BehaviorSnapshot]. Times are relative to the moment of the snapshot. */
data class NodeSnapshot(
    /** The full path, `region/state/…`. */
    val path: String,
    /** Ticks spent in this state. */
    val enteredAgo: Long,
    /** For each `after` transition of the state, in file order: ticks until it fires; negative is already due. */
    val afterIn: List<Long> = emptyList(),
    /** For each `on_tick` of the state, in file order: ticks until it runs next. */
    val ticksIn: List<Long> = emptyList(),
)

/** The value of one variable (R-BHV-16) in a [BehaviorSnapshot]. */
data class VarSnapshot(
    val value: Any?,
    /** Ticks until `ttl` expires, or null without `ttl`. */
    val ttlIn: Long? = null,
    /** The fractional part of an `int` decay that has not been applied yet. */
    val decayCarry: Double = 0.0,
)

/**
 * A transition that was waiting for an exit animation: the states below [common] of the saved path are still to be
 * entered, after the `do:` of the transition with the key [transition].
 */
data class EnteringSnapshot(
    val common: Int,
    val transition: String? = null,
)

/**
 * Everything the runtime needs to continue after a restart (R-BHV-21): the active path of every region, the history
 * of composites, the variables and the rising edges of `when` conditions. PDC storage is a codec of this class.
 */
data class BehaviorSnapshot(
    val behaviorId: String,
    val regions: Map<String, List<NodeSnapshot>>,
    val history: Map<String, String> = emptyMap(),
    val vars: Map<String, VarSnapshot> = emptyMap(),
    /** Keys of `when` transitions whose condition was true at the last tick. */
    val conditions: Set<String> = emptySet(),
    /** Regions of [regions] whose transition was not finished, by name. */
    val entering: Map<String, EnteringSnapshot> = emptyMap(),
)
