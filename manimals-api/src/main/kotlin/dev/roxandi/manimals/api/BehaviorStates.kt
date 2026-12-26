package dev.roxandi.manimals.api

import org.bukkit.entity.Mob

/**
 * A state of a behavior written in code, used as `class: <id>` in a behavior file. Outside it is a state like any
 * other, with its transitions and animations. Register it in [AnimalModule.onLoad].
 */
public interface BehaviorStateType : RegistryEntry {
    /** Optional scalar parameters and their permitted values. An empty schema keeps legacy free-form params. */
    public val parameterChoices: Map<String, Set<String>> get() = emptyMap()

    /** A new state for one stay of one animal. Compiled [params] are immutable and shared across animals. */
    public fun create(params: Map<String, String>): BehaviorState
}

/** Whether a [BehaviorState] has more to do. */
public enum class BehaviorStatus {
    /** The state goes on. */
    RUNNING,

    /** Finished: the behavior gets the event `goal_done` and the state is not ticked any more. */
    DONE,

    /** Cannot go on: the behavior gets the event `goal_failed` and the state is not ticked any more. */
    FAILED,
}

/** The code of one stay in a state. Every method runs on the thread of the body. */
public interface BehaviorState {
    /** The animal entered the state. */
    public fun onEnter(
        animal: Animal,
        body: Mob,
    ) {}

    /** Called after each decision of the behavior while the state is active and [BehaviorStatus.RUNNING]. */
    public fun onTick(
        animal: Animal,
        body: Mob,
    ): BehaviorStatus = BehaviorStatus.RUNNING

    /** The animal left the state, or is unloaded while in it. */
    public fun onExit(
        animal: Animal,
        body: Mob,
    ) {}
}
