package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.BehaviorState
import dev.roxandi.manimals.api.BehaviorStateType
import dev.roxandi.manimals.api.BehaviorStatus
import dev.roxandi.manimals.api.Registry
import dev.roxandi.manimals.api.providers.CropProvider
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.behavior.Call
import dev.roxandi.manimals.engine.behavior.Intent
import dev.roxandi.manimals.engine.behavior.State
import dev.roxandi.manimals.engine.time.GameClock
import org.bukkit.entity.Entity
import java.util.concurrent.ConcurrentHashMap

private val MECHANICS = (CORE_MECHANICS + BRIDGE_MECHANICS).associateBy { it.id }

/**
 * Turns a decision into changes of the world: the goal and the code of the new states, then the actions in their
 * order. Every method belongs to the thread of the animal; what is done to somebody else is scheduled on their own.
 */
@Suppress("LongParameterList", "TooManyFunctions")
internal class IntentApplier(
    private val targeters: Targeters,
    private val effects: BehaviorEffects,
    private val states: Registry<BehaviorStateType>,
    private val brainOf: (Entity) -> Brain?,
    private val scheduler: AnimalScheduler,
    private val clock: GameClock,
    private val log: (String) -> Unit,
    /** The plantings of the crop bridge (R-BRG-05); null without the bridge. */
    private val crops: () -> CropProvider? = { null },
) {
    private val warned = ConcurrentHashMap.newKeySet<String>()

    fun apply(
        brain: Brain,
        intents: List<Intent>,
        active: Map<String, List<State>>,
    ) {
        val pose = brain.pose(active)
        brain.animator?.pose = pose
        brain.profile?.pose = pose
        goals(brain, active)
        coded(brain, active)
        val activity = brain.activityPath(active)
        intents.forEach { intent ->
            when (intent) {
                // The loop of a state comes from the pose.
                is Intent.Animation -> {
                    if (intent.once) brain.playOnce(clock.tick, intent.name)
                }

                is Intent.Action -> {
                    if (brain.fullDetail || (intent.call.name != "sound" && intent.call.name != "particles")) {
                        act(brain, intent.call, intent.targeter, activity)
                    }
                }
            }
        }
    }

    private fun goals(
        brain: Brain,
        active: Map<String, List<State>>,
    ) {
        val activity = brain.activityPath(active)
        if (brain.order?.path != activity) brain.order = null
        val state = active.goalState()
        val had = brain.movement
        val entered = state?.let { brain.entered.getValue(it.path) } ?: 0L
        // A state that is entered again (`on: goal_done -> patrol`) starts its goal again, so the finished run goes.
        val now = brain.goal
        val same = now != null && state?.path == now.path && entered == now.entered && now.run.matches(state.goal)
        if (!same) {
            brain.goal = state?.let { Movement(run(brain, checkNotNull(it.goal), null), it.path, entered) }
        }
        if (had != null && brain.movement == null) effects.halt(brain.body)
    }

    private fun run(
        brain: Brain,
        call: Call,
        target: Target?,
    ) = GoalRun(call, brain, targeters, effects, { clock.tick }, target)

    /** One tick of the movement; its end is told to the behavior. */
    fun move(brain: Brain) {
        val run = brain.movement?.run ?: return
        if (run.status != BehaviorStatus.RUNNING) return
        when (run.tick()) {
            BehaviorStatus.DONE -> brain.inbox += BehaviorEvent("goal_done")
            BehaviorStatus.FAILED -> if (!run.interrupted) brain.inbox += BehaviorEvent("goal_failed")
            BehaviorStatus.RUNNING -> Unit
        }
    }

    // Keep the failed run until the state is entered again, including after a load.
    fun interruptFollow(brain: Brain): Boolean {
        brain.activeOwnerFollow()?.let { (state, entered) ->
            val goal = brain.goal
            if (goal?.path != state.path || goal.entered != entered || goal.run.call !== state.goal) {
                brain.goal = Movement(run(brain, checkNotNull(state.goal), null), state.path, entered)
            }
        }
        val ordered = brain.order?.run?.cancelOwnerFollow() == true
        if (brain.goal?.run?.cancelOwnerFollow() != true && !ordered) return false
        brain.inbox += BehaviorEvent("owner_unreachable")
        brain.inbox += BehaviorEvent("goal_failed")
        return true
    }

    // ponytail: a state that is left and entered again in one decision keeps its code instance.
    private fun coded(
        brain: Brain,
        active: Map<String, List<State>>,
    ) {
        val now = active.values.flatten().filter { it.classId != null }
        val paths = now.map { it.path }.toSet()
        brain.coded.keys
            .filter { it !in paths }
            .forEach { leave(brain, it) }
        now.forEach { state ->
            val running =
                brain.coded[state.path]
                    ?: enter(brain, state)?.also { brain.coded[state.path] = it }
                    ?: return@forEach
            if (running.status != BehaviorStatus.RUNNING) return@forEach
            running.status = guarded(state.path) { running.state.onTick(brain.animal, brain.body) }
                ?: BehaviorStatus.FAILED
            when (running.status) {
                BehaviorStatus.DONE -> brain.inbox += BehaviorEvent("goal_done")
                BehaviorStatus.FAILED -> brain.inbox += BehaviorEvent("goal_failed")
                BehaviorStatus.RUNNING -> Unit
            }
        }
    }

    @Suppress("ReturnCount")
    private fun enter(
        brain: Brain,
        state: State,
    ): Coded? {
        val type = stateId(checkNotNull(state.classId))?.let(states::get) ?: return null
        if (brain.animal.profile.id != "legacy" && !brain.animal.profile.allows(type.id.value)) return null
        val animal: Animal = brain.animal
        val code: BehaviorState = guarded(state.path) { type.create(state.params) } ?: return null
        guarded(state.path) { code.onEnter(animal, brain.body) }
        return Coded(code)
    }

    /** Leaves the code state at [path], also when the animal is unloaded. */
    fun leave(
        brain: Brain,
        path: String,
    ) {
        val running = brain.coded.remove(path) ?: return
        guarded(path) { running.state.onExit(brain.animal, brain.body) }
    }

    // Code of a module must not stop the behavior of the animal.
    @Suppress("TooGenericExceptionCaught")
    private fun <T> guarded(
        path: String,
        code: () -> T,
    ): T? =
        try {
            code()
        } catch (e: RuntimeException) {
            if (warned.add(path)) log("MAnimals: the code of the state $path failed: $e")
            null
        }

    private fun act(
        brain: Brain,
        call: Call,
        targeter: Call?,
        activity: String,
    ) {
        val mechanic = MECHANICS[call.name]
        if (mechanic == null) {
            // TODO(Q-105): the module of this mechanic is not written yet.
            if (warned.add(call.name)) log("MAnimals: the mechanic ${call.name} does nothing yet")
            return
        }
        if (!usable(mechanic) || !brain.allowed(mechanic)) return
        val order: (Call, Target?) -> Unit = { goal, target ->
            brain.order = Movement(run(brain, goal, target), activity)
        }
        if (mechanic.moves) {
            move(brain, mechanic, call, targeter, order)
        } else {
            targets(brain, mechanic, targeter).forEach { target ->
                val entity = target.entity
                val use = use(brain, call, target, order)
                when {
                    entity == null -> {
                        scheduler.runAtRegion(target.at) {
                            // A block action can also feed the animal, which may have moved before delivery.
                            if (brain.body.local() && brainOf(brain.body) === brain) mechanic.apply(use)
                        }
                    }

                    entity == brain.body -> {
                        mechanic.apply(use)
                    }

                    else -> {
                        scheduler.runOnEntity(entity) {
                            if (current(use, mechanic, targeter)) mechanic.apply(use)
                        }
                    }
                }
            }
        }
    }

    private fun current(
        use: MechanicUse,
        mechanic: Mechanic,
        targeter: Call?,
    ): Boolean {
        val entity = use.target?.entity ?: return false
        val receiver = brainOf(entity)
        val inRange = targeter?.name != "flock" || targeters.inRange(use.self, receiver, targeter.args)
        val bound = brainOf(use.self.body) === use.self && receiver === use.brain
        return bound && inRange && receiver?.allowed(mechanic) != false
    }

    private fun move(
        brain: Brain,
        mechanic: Mechanic,
        call: Call,
        targeter: Call?,
        order: (Call, Target?) -> Unit,
    ) {
        if (mechanic is MovementMechanic && targeter?.name == "owner") {
            order(Call(call.name, call.args + ("target" to "owner"), call.source), null)
        } else {
            val target = targets(brain, mechanic, targeter).firstOrNull()
            if (targeter == null || target != null) mechanic.apply(use(brain, call, target, order))
        }
    }

    // R-BRG-05: a word of a bridge is off without the plugin and without the bridge, even when both are installed.
    private fun usable(mechanic: Mechanic): Boolean {
        if (mechanic.plugin == null || crops() != null) return true
        if (warned.add(mechanic.id)) {
            log("MAnimals: the mechanic ${mechanic.id} does nothing without the bridge of ${mechanic.plugin}")
        }
        return false
    }

    private fun Brain.allowed(mechanic: Mechanic): Boolean {
        val policy = animal.profile
        return when (mechanic) {
            CommandMechanic, JumpMechanic, LeapMechanic -> edits(body.location)
            ThrowRiderMechanic -> policy.allows("riding")
            EmotionMechanic -> policy.allows("emotions")
            NeedMechanic -> policy.allows("needs")
            AnimationMechanic, TintMechanic, BoneVisibleMechanic -> policy.allows("animation")
            else -> true
        }
    }

    private fun use(
        brain: Brain,
        call: Call,
        target: Target?,
        order: (Call, Target?) -> Unit,
    ) = MechanicUse(call, brain, target, target?.entity?.let(brainOf), effects, order, clock.tick, crops)

    private fun targets(
        brain: Brain,
        mechanic: Mechanic,
        targeter: Call?,
    ): List<Target> {
        if (targeter != null) return targeters.find(brain, targeter.name, targeter.args, clock.tick)
        // Without a targeter: itself, but a movement has nowhere to go to unless its goal says.
        return if (mechanic.moves) emptyList() else listOf(Target(brain.body))
    }
}
