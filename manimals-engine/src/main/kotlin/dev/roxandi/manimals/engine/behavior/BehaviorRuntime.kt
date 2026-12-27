package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.expr.ConditionContext
import dev.roxandi.manimals.engine.expr.evaluateGame
import dev.roxandi.manimals.engine.expr.test
import dev.roxandi.manimals.engine.random.RandomSource
import dev.roxandi.manimals.engine.time.GameClock
import java.util.Collections
import java.util.IdentityHashMap

// How many passes of events one tick takes before the runtime gives up (R-BHV-17).
private const val MAX_EVENT_PASSES = 8

// How many transitions one region may take in one tick before it is stopped (R-BHV-17).
private const val MAX_TRANSITIONS = 8

// An interrupt at or above this priority leaves a state before its `min_time` (R-BHV-10).
private const val FORCE_PRIORITY = 100

// The event of the `goto` mechanic; no config can write this name.
private const val GOTO = "@goto"

// Events that make `choose` run again at once (R-BHV-13).
// The deadline of a time transition whose chance failed: far enough, and a snapshot can still add to it.
private const val NEVER = Long.MAX_VALUE / 4

private val CHOOSE_EVENTS = setOf("need_low", "need_critical", "emotion_above")

/**
 * The executor of one [CompiledBehavior] at virtual time (R-BHV-05 … R-BHV-17, R-BHV-21).
 *
 * One instance belongs to one animal and is ticked on that animal's thread; it is not thread safe. The world is
 * never touched: the result of [tick] is a list of [Intent], and the host applies it. The engine still owns the
 * variables, the history and the rising edges, so a restart or `/ma reload` resumes exactly where it was.
 */
@Suppress(
    "TooManyFunctions",
    "LargeClass",
    "CyclomaticComplexMethod",
    "ReturnCount",
    "LoopWithTooManyJumpStatements",
    "ComplexCondition",
)
class BehaviorRuntime(
    behavior: CompiledBehavior,
    private val clock: GameClock,
    private var random: RandomSource,
    private val host: BehaviorHost,
    snapshot: BehaviorSnapshot? = null,
    /** `force_priority` of `config.yml` (R-BHV-10). */
    private val forcePriority: () -> Int = { FORCE_PRIORITY },
) {
    var behavior: CompiledBehavior = behavior
        private set

    private val context = Values()
    private val regions = LinkedHashMap<String, RegionState>()
    private val history = HashMap<String, String>()
    private val conditions = HashMap<String, Boolean>()
    private val lastExit = HashMap<String, Long>()

    // States closed by the `cooldown` mechanic, with the tick when they open.
    private val closed = HashMap<String, Long>()
    private val keys = IdentityHashMap<Transition, String>()
    private var vars = BehaviorVariables(behavior.vars, clock, host::warn, snapshot?.vars)
    private val pending = ArrayList<BehaviorEvent>()
    private val delayed = ArrayList<PendingAction>()

    // The scores of the last `choose`, for `/ma inspect` and the debug tag.
    private val lastChoose = LinkedHashMap<String, Double>()

    /** Ticks when a delayed action has to be applied. */
    private class PendingAction(
        val at: Long,
        val action: Action,
    )

    private class ActiveNode(
        val state: State,
        var enteredAt: Long,
        /** A deadline for each `after` transition of [state] (transitions, then interrupts). */
        val after: MutableList<Long>,
        /** A next time for each `on_tick` of [state]. */
        val ticks: MutableList<Long>,
    )

    private class RegionState(
        val region: Region,
        var chain: List<ActiveNode>,
    ) {
        /** Deadlines of the `after` transitions of the region itself, counted from entering the active leaf. */
        val after = IdentityHashMap<Transition, Long>()

        /** When the `choose` of a state has to run next. */
        val chooseDue = HashMap<String, Long>()

        /** Events already used by a transition of this region in this tick. */
        val used = Collections.newSetFromMap(IdentityHashMap<BehaviorEvent, Boolean>())

        /** Condition transitions that fired in this tick: leaving a state arms them again, but for the next one. */
        val fired = Collections.newSetFromMap(IdentityHashMap<Transition, Boolean>())

        /** `done` transitions whose chance failed since the last move. */
        val refused = Collections.newSetFromMap(IdentityHashMap<Transition, Boolean>())

        var timeUsed = false
        var steps = 0

        /** The second half of a transition that waits for an exit animation, and what came in the meantime. */
        var waiting: Waiting? = null
        val held = ArrayList<BehaviorEvent>()
    }

    private class Waiting(
        val until: Long,
        val move: Move,
        val moved: List<ActiveNode>,
        val common: Int,
    )

    /** A transition that can fire now. [event] is the event it takes, if its trigger is an event. */
    private class Candidate(
        val transition: Transition,
        val event: BehaviorEvent? = null,
    )

    init {
        index(behavior)
        build(behavior)
        snapshot?.let(::restore)
    }

    // ---- public ----

    /** The full path of the active leaf of [region], or null when there is no such region. */
    fun activePath(region: String): String? {
        val state = regions[region] ?: return null
        return state.chain
            .last()
            .state.path
    }

    /** The active states of [region], from its top-level state down to the leaf. */
    fun activeStates(region: String): List<State> {
        val state = regions[region] ?: return emptyList()
        return state.chain.map { it.state }
    }

    /**
     * The tick each active state of [region] was entered at, by path. A state that is entered again has a new tick,
     * which is how a host tells the second visit from the first.
     */
    fun entryTicks(region: String): Map<String, Long> =
        regions[region]?.chain?.associate { it.state.path to it.enteredAt }.orEmpty()

    /** A value of a variable, for the host and for tests. */
    fun varValue(name: String): Any? = vars.get(name)

    /** Sets a variable the way the `var` mechanic of DSL §6 does. */
    fun setVar(
        name: String,
        value: Any?,
    ) {
        vars.set(name, value)
    }

    /** Queues an event for the next [tick], as a signal of another animal does (R-BHV-15). */
    fun receive(event: BehaviorEvent) {
        pending += event
    }

    /** Look at active handlers only. Guards, timers and chance belong to the actual decision. */
    fun handles(event: BehaviorEvent): Boolean {
        fun List<Transition>.accepts(): Boolean =
            any { transition -> (transition.trigger as? Trigger.On)?.let { matches(it.event, event) } == true }

        return behavior.triggers.any { it.actions.isNotEmpty() && matches(it.event, event) } ||
            regions.values.any { state ->
                state.waiting == null &&
                    (
                        state.region.interrupts.accepts() || state.region.transitions.accepts() ||
                            state.chain.any { it.state.interrupts.accepts() || it.state.transitions.accepts() }
                    )
            }
    }

    /** The scores of the last utility choice, by state path; empty before the first one. */
    fun chooseScores(): Map<String, Double> = lastChoose.toMap()

    /** Evaluate one revocable order. Only the returned runtime sees this tick until the host adopts it. */
    fun stage(
        events: List<BehaviorEvent>,
        checkConditions: Boolean,
        receipt: EventReceipt,
    ): Pair<BehaviorRuntime, List<Intent>> {
        // A persisted snapshot omits queued inputs, delayed actions and live transition deadlines.
        val next = BehaviorRuntime(behavior, clock, random.stream(clock.tick), host, forcePriority = forcePriority)
        next.vars = BehaviorVariables(vars)
        next.history.putAll(history)
        next.conditions.putAll(conditions)
        next.lastExit.putAll(lastExit)
        next.closed.putAll(closed)
        next.lastChoose.putAll(lastChoose)
        next.pending.addAll(pending)
        next.delayed.addAll(delayed)
        regions.forEach { (name, state) -> next.regions[name] = state.copy() }
        val intents = next.tick(events, checkConditions, receipt)
        // Isolate order rolls from the ordinary decision stream, including when authorization expires.
        next.random = random
        return next to intents
    }

    private fun RegionState.copy(): RegionState {
        fun ActiveNode.copy() = ActiveNode(state, enteredAt, after.toMutableList(), ticks.toMutableList())
        val next = RegionState(region, chain.map { it.copy() })
        next.after.putAll(after)
        next.chooseDue.putAll(chooseDue)
        next.refused.addAll(refused)
        next.held.addAll(held)
        next.waiting =
            waiting?.let { wait ->
                Waiting(wait.until, wait.move, wait.moved.map { it.copy() }, wait.common)
            }
        return next
    }

    /**
     * Moves the region [region] to [state] on the next [tick], as the `goto` mechanic does (R-EMO-02); false when the
     * behavior has no such state.
     */
    fun goto(
        region: String,
        state: String,
    ): Boolean {
        val path = "$region/$state"
        if (behavior.states[path] == null) return false
        pending += BehaviorEvent(GOTO, mapOf("state" to path))
        return true
    }

    /**
     * Advances the behavior by one tick and returns what the host has to apply. [events] are the
     * events of this tick, already filtered for this animal. Never throws on a compiled graph: a broken state stops
     * its region until the next tick and is written to the host log (R-BHV-17). [conditions] says whether this tick
     * looks at the `when` conditions; events, guards and timers are always taken (R-SIM-01).
     */
    fun tick(
        events: List<BehaviorEvent> = emptyList(),
        checkConditions: Boolean = true,
    ): List<Intent> = tick(events, checkConditions, null)

    /** A tracked command goes to the first region that takes it, then to reactions if no region did. */
    fun tick(
        events: List<BehaviorEvent>,
        checkConditions: Boolean = true,
        receipt: EventReceipt?,
    ): List<Intent> {
        val intents = ArrayList<Intent>()
        vars.advance()
        var batch = ArrayList<BehaviorEvent>(pending.size + events.size)
        batch += pending
        batch += events
        pending.clear()
        regions.values.forEach {
            it.used.clear()
            it.fired.clear()
            it.timeUsed = false
            it.steps = 0
        }
        var pass = 0
        do {
            val local = ArrayList<BehaviorEvent>()
            for (state in regions.values) {
                step(state, batch, intents, local, checkConditions)
                if (receipt != null && !receipt.handled && receipt.event in state.used) receipt.consume(batch)
            }
            reactions(batch, intents, local, receipt)
            batch = local
            pass++
        } while (batch.isNotEmpty() && pass < MAX_EVENT_PASSES)
        if (batch.isNotEmpty()) {
            host.warn(
                "the signals of tick ${clock.tick} did not settle after $MAX_EVENT_PASSES passes: " +
                    batch.joinToString { it.name },
            )
        }
        tickActions(intents)
        delayedActions(intents)
        if (receipt != null) {
            regions.values.forEach { state -> state.held.removeIf { it === receipt.event } }
        }
        return intents
    }

    private fun EventReceipt.consume(batch: MutableList<BehaviorEvent>) {
        handled = true
        // Other events, including equal but independently emitted commands, still broadcast.
        if (event.name == "command") batch.removeIf { it === event }
    }

    /**
     * Moves the animal to a new graph (R-BHV-21): a region keeps its path when that path still exists, otherwise it
     * starts at `initial` with a warning. History and variables with the same name and type are kept.
     */
    fun rebind(behavior: CompiledBehavior) {
        val now = clock.tick
        val entering = snapshot().entering
        val previous = LinkedHashMap(regions)
        this.behavior = behavior
        index(behavior)
        conditions.keys.retainAll(keys.values.toSet())
        regions.clear()
        behavior.regions.forEach { region ->
            val old = previous[region.name]
            val target = old?.waiting?.moved ?: old?.chain
            val oldPath = target?.last()?.state?.path
            val chain = oldPath?.let { chainFor(region, it, now) }
            if (oldPath != null && chain == null) {
                host.warn("the state $oldPath is gone: region ${region.name} starts at ${region.initial.path}")
            }
            val built = chain ?: chainFor(region, region.initial.path, now).orEmpty()
            carry(old?.chain, built)
            val state = RegionState(region, built)
            resetRegionAfter(state)
            chooseDueAfterEntry(state, built, now)
            regions[region.name] = state
            if (chain != null) entering[region.name]?.let { resume(state, it) }
        }
        closed.keys.retainAll(behavior.states::containsKey)
        history.entries.retainAll { (path, child) -> validHistory(path, child) }
        lastExit.keys.retainAll(behavior.states::containsKey)
        vars.rebind(behavior.vars)
    }

    /** Everything needed to continue after a restart (R-BHV-21). */
    fun snapshot(): BehaviorSnapshot {
        val now = clock.tick
        val entering = LinkedHashMap<String, EnteringSnapshot>()
        val nodes =
            regions.mapValues { (name, state) ->
                // A region that waits has left its old states for good: what it enters is saved, with fresh timers.
                val waiting = state.waiting
                val chain =
                    if (waiting == null) {
                        state.chain
                    } else {
                        entering[name] = EnteringSnapshot(waiting.common, waiting.move.transition?.let(keys::get))
                        state.chain.subList(0, waiting.common) + waiting.moved.drop(waiting.common)
                    }
                chain.mapIndexed { index, node ->
                    val from = if (waiting != null && index >= waiting.common) node.enteredAt else now
                    NodeSnapshot(
                        node.state.path,
                        from - node.enteredAt,
                        node.after.map { it - from },
                        node.ticks.map { it - from },
                    )
                }
            }
        return BehaviorSnapshot(
            behavior.id,
            nodes,
            history.toMap(),
            vars.snapshot(),
            conditions.filterValues { it }.keys.toSet(),
            entering,
        )
    }

    // ---- the tick of one region ----

    private fun step(
        state: RegionState,
        batch: List<BehaviorEvent>,
        intents: MutableList<Intent>,
        local: MutableList<BehaviorEvent>,
        checkConditions: Boolean,
    ) {
        // TODO(Q-102): a region that waits takes no transition; its events are kept until it has moved.
        state.waiting?.let { waiting ->
            if (clock.tick < waiting.until) {
                state.held += batch
                return
            }
            state.waiting = null
            enter(state, waiting.move, waiting.moved, waiting.common, intents, local)
        }
        val events = state.held + batch
        state.held.clear()
        val visited = ArrayList<String>()
        if (events.any { it.name in CHOOSE_EVENTS }) {
            val now = clock.tick
            state.chain.forEach { node ->
                if (node.state.choose != null) state.chooseDue[node.state.path] = now
            }
        }
        while (state.steps < MAX_TRANSITIONS && state.waiting == null) {
            val forced = forcedTransition(state, intents, local)
            if (forced) {
                state.steps++
                visited += leafPath(state)
                continue
            }
            if (goTo(state, events, intents, local)) {
                state.steps++
                visited += leafPath(state)
                continue
            }
            val candidate = candidate(state, events, checkConditions)
            if (candidate != null) {
                if (apply(state, candidate.transition, intents, local)) {
                    candidate.event?.let(state.used::add)
                    if (candidate.transition.trigger is Trigger.After) state.timeUsed = true
                    if (candidate.transition.trigger is Trigger.When) state.fired += candidate.transition
                    state.steps++
                    visited += leafPath(state)
                    continue
                }
            }
            if (choose(state, intents, local)) {
                state.steps++
                visited += leafPath(state)
                continue
            }
            break
        }
        if (state.waiting != null) state.held += events.filterNot { it in state.used }
        if (state.steps >= MAX_TRANSITIONS) {
            host.warn(
                "region ${state.region.name} is stopped until the next tick: " +
                    (visited + leafPath(state)).joinToString(" -> "),
            )
        }
    }

    private fun forcedTransition(
        state: RegionState,
        intents: MutableList<Intent>,
        local: MutableList<BehaviorEvent>,
    ): Boolean {
        if (state.timeUsed) return false
        val now = clock.tick
        for ((depth, node) in state.chain.withIndex().reversed()) {
            val limit = node.state.maxTime ?: continue
            if (now - node.enteredAt < limit.ticks) continue
            val timeout =
                node.state.transitions.firstOrNull {
                    val trigger = it.trigger
                    trigger is Trigger.On && trigger.event.name == "timeout"
                }
            // The way out is forced: a failing guard falls back to the initial of the parent, chance is ignored.
            if (timeout != null && (timeout.guard == null || timeout.guard.test(context))) {
                val move = Move(timeout.target, timeout.actions, timeout.history, depth, timeout)
                if (apply(state, move, intents, local)) {
                    state.timeUsed = true
                    return true
                }
            }
            val parent = node.state.parentPath
            val target =
                if (parent == null) {
                    state.region.initial.path
                } else {
                    behavior.states[parent]?.initial?.path ?: parent
                }
            if (apply(state, Move(target, emptyList(), keep = depth), intents, local)) {
                state.timeUsed = true
                return true
            }
        }
        return false
    }

    // The `goto` mechanic: a move like any other, so `min_time` and `cooldown` hold it back.
    private fun goTo(
        state: RegionState,
        events: List<BehaviorEvent>,
        intents: MutableList<Intent>,
        local: MutableList<BehaviorEvent>,
    ): Boolean {
        val event =
            events.firstOrNull {
                it.name == GOTO && it !in state.used && (it.args["state"] as String).startsWith("${state.region.name}/")
            } ?: return false
        state.used += event
        val target = event.args["state"] as String
        return !blocked(state, target, false) && apply(state, Move(target, emptyList()), intents, local)
    }

    private fun candidate(
        state: RegionState,
        events: List<BehaviorEvent>,
        checkConditions: Boolean,
    ): Candidate? {
        val region = state.region
        val groups = ArrayList<Pair<Transition, Boolean>>()
        groups += ordered(region.interrupts).map { it to true }
        state.chain.forEach { node -> groups += ordered(node.state.interrupts).map { it to true } }
        state.chain.asReversed().forEach { node -> groups += ordered(node.state.transitions).map { it to false } }
        groups += ordered(region.transitions).map { it to false }
        for ((transition, interrupt) in groups) {
            // A blocked transition does not consume its event or its rising edge: it gets its chance later.
            if (blocked(state, transition.target, interrupt && transition.priority >= forcePriority())) continue
            if (!due(state, transition, events, checkConditions)) continue
            val target = if (transition.history) history[transition.target] ?: transition.target else transition.target
            if (statesFor(state.region, target) == null) continue
            val event =
                (transition.trigger as? Trigger.On)?.let { trigger ->
                    events.firstOrNull { it !in state.used && matches(trigger.event, it) }
                }
            return Candidate(transition, event)
        }
        return null
    }

    private fun ordered(transitions: List<Transition>): List<Transition> =
        if (transitions.size < 2) transitions else transitions.sortedByDescending { it.priority }

    private fun due(
        state: RegionState,
        transition: Transition,
        events: List<BehaviorEvent>,
        checkConditions: Boolean,
    ): Boolean {
        val now = clock.tick
        val event =
            (transition.trigger as? Trigger.On)?.let { trigger ->
                events.firstOrNull { it !in state.used && matches(trigger.event, it) }
            }
        val triggered =
            when (val trigger = transition.trigger) {
                is Trigger.After -> {
                    !state.timeUsed && now >= deadline(state, transition)
                }

                Trigger.Done -> {
                    transition !in state.refused &&
                        state.chain
                            .lastOrNull()
                            ?.state
                            ?.final == true
                }

                is Trigger.On -> {
                    event != null
                }

                is Trigger.When -> {
                    if (!checkConditions || transition in state.fired) return false
                    val key = keys[transition]
                    val value = trigger.condition.test(context)
                    if (key == null) {
                        value
                    } else {
                        val was = conditions[key] ?: false
                        conditions[key] = value
                        value && !was
                    }
                }
            }
        if (!triggered) return false
        // A transition that cannot fire keeps its event and its rising edge for the next one.
        if (transition.guard?.test(context) == false) return false
        val chance = transition.chance
        if (chance == null || random.nextDouble() < chance) return true
        refuse(state, transition)
        return false
    }

    // One roll for one moment (R-BHV-07): time and `done` come once until the state is entered again. An event and
    // the edge of a condition are over by themselves.
    private fun refuse(
        state: RegionState,
        transition: Transition,
    ) {
        if (transition.trigger == Trigger.Done) state.refused += transition
        if (transition.trigger !is Trigger.After) return
        if (transition in state.after) state.after[transition] = NEVER
        state.chain.forEach { node ->
            val index = afterTransitions(node.state).indexOfFirst { it === transition }
            if (index >= 0) node.after[index] = NEVER
        }
    }

    private fun blocked(
        state: RegionState,
        target: String,
        bypass: Boolean,
    ): Boolean {
        val now = clock.tick
        if (!bypass) {
            state.chain.forEach { node ->
                val min = node.state.minTime ?: return@forEach
                if (now - node.enteredAt < min.ticks && !inside(node.state.path, target)) return true
            }
        }
        val states = statesFor(state.region, target) ?: return false
        return states.any { node ->
            if (now < (closed[node.path] ?: now)) return@any true
            val cooldown = node.cooldown ?: return@any false
            val exit = lastExit[node.path] ?: return@any false
            now - exit < cooldown.ticks
        }
    }

    private fun choose(
        state: RegionState,
        intents: MutableList<Intent>,
        local: MutableList<BehaviorEvent>,
    ): Boolean {
        val now = clock.tick
        for (node in state.chain.asReversed()) {
            val choose = node.state.choose ?: continue
            if (state.chooseDue.getOrDefault(node.state.path, now) > now) continue
            state.chooseDue[node.state.path] = now + choose.every.ticks
            val target = pick(state, choose) ?: continue
            // The option that is active already, itself or through a child of it.
            if (inside(target, leafPath(state))) continue
            if (apply(state, Move(target, emptyList()), intents, local)) return true
        }
        return false
    }

    private fun pick(
        state: RegionState,
        choose: Choose,
    ): String? {
        val current = leafPath(state)
        var best: String? = null
        var bestScore = Double.NEGATIVE_INFINITY
        // Only the options of this choose are replaced; another region keeps its last scores.
        choose.options.forEach { lastChoose.remove(it.target) }
        choose.options.forEach { option ->
            if (option.condition?.test(context) == false) return@forEach
            if (blocked(state, option.target, false)) return@forEach
            var score = option.score.evaluateGame(context, Double.NEGATIVE_INFINITY)
            if (!score.isFinite() || score < choose.threshold) return@forEach
            if (inside(option.target, current)) score += choose.inertia
            score += (random.nextDouble() * 2 - 1) * choose.noise
            lastChoose[option.target] = score
            if (score > bestScore) {
                bestScore = score
                best = option.target
            }
        }
        return best
    }

    // ---- applying a move ----

    private class Move(
        val target: String,
        val actions: List<Action>,
        val history: Boolean = false,
        /** At most this many states of the active chain stay: the ones below are left even if entered again. */
        val keep: Int = Int.MAX_VALUE,
        /** The transition the move comes from, to find its actions again after a restart. */
        val transition: Transition? = null,
    )

    private fun apply(
        state: RegionState,
        transition: Transition,
        intents: MutableList<Intent>,
        local: MutableList<BehaviorEvent>,
    ): Boolean {
        val move = Move(transition.target, transition.actions, transition.history, transition = transition)
        return apply(state, move, intents, local)
    }

    private fun apply(
        state: RegionState,
        move: Move,
        intents: MutableList<Intent>,
        local: MutableList<BehaviorEvent>,
    ): Boolean {
        val now = clock.tick
        val remembered = move.history || behavior.states[move.target]?.history != null
        // Entering a composite state with `history` restores it (R-BHV-04, R-BHV-11).
        val target = if (remembered) history[move.target] ?: move.target else move.target
        val moved = chainFor(state.region, target, now) ?: return false
        val old = state.chain
        // A transition to the state it is already in leaves it and enters it again, so its timers restart.
        val shared =
            if (old.last().state.path == moved.last().state.path) {
                maxOf(0, old.size - 1)
            } else {
                common(old, moved)
            }
        val common = minOf(shared, move.keep)
        for (index in old.indices.reversed()) {
            if (index < common) break
            val node = old[index]
            lastExit[node.state.path] = now
            // A condition of a state that was left counts again when the state is entered next (R-BHV-06).
            (node.state.transitions + node.state.interrupts).forEach { conditions.remove(keys[it]) }
            when (node.state.history) {
                History.SHALLOW -> {
                    history[node.state.path] = old.getOrNull(index + 1)?.state?.path ?: node.state.path
                }

                History.DEEP -> {
                    history[node.state.path] = old.last().state.path
                }

                null -> {
                }
            }
            perform(node.state.onExit, intents, local)
            node.state.exitAnim?.let { intents += Intent.Animation(it, once = true) }
        }
        // The outermost exit animation is the last one asked for, so it is the one to wait for.
        val exit = old.drop(common).firstNotNullOfOrNull { it.state.exitAnim }
        val wait = exit?.let(host::animationWait) ?: 0
        if (wait > 0) {
            state.waiting = Waiting(now + wait, move, moved, common)
        } else {
            enter(state, move, moved, common, intents, local)
        }
        return true
    }

    private fun enter(
        state: RegionState,
        move: Move,
        moved: List<ActiveNode>,
        common: Int,
        intents: MutableList<Intent>,
        local: MutableList<BehaviorEvent>,
    ) {
        val now = clock.tick
        // After a wait the states are entered later than the transition began, and their timers with them.
        moved.drop(common).forEach { node ->
            val late = now - node.enteredAt
            node.enteredAt = now
            node.after.replaceAll { it + late }
            node.ticks.replaceAll { it + late }
        }
        perform(move.actions, intents, local)
        state.chain = state.chain.subList(0, common) + moved.subList(common, moved.size)
        val entered = state.chain.drop(common)
        entered.forEach { perform(it.state.onEnter, intents, local) }
        entered.forEach { node ->
            node.state.enterAnim?.let { intents += Intent.Animation(it, once = true) }
            node.state.animation?.let { intents += Intent.Animation(it) }
        }
        chooseDueAfterEntry(state, entered, now)
        resetRegionAfter(state)
        state.refused.clear()
    }

    private fun chooseDueAfterEntry(
        state: RegionState,
        entered: List<ActiveNode>,
        now: Long,
    ) {
        // TODO(Q-210): entering a state with `choose` makes the choice due at once, as R-BHV-13 reads; whether it
        // should wait `choose.every` so that `/ma behavior set` keeps the state is an open question for the owner.
        entered.forEach { node ->
            if (node.state.choose != null) state.chooseDue[node.state.path] = now
        }
    }

    private fun resetRegionAfter(state: RegionState) {
        state.after.clear()
        val leaf = state.chain.lastOrNull() ?: return
        (state.region.transitions + state.region.interrupts).forEach { transition ->
            val trigger = transition.trigger as? Trigger.After ?: return@forEach
            state.after[transition] = leaf.enteredAt + pick(trigger.ticks)
        }
    }

    // ---- actions, reactions, timers ----

    private fun perform(
        actions: List<Action>,
        intents: MutableList<Intent>,
        local: MutableList<BehaviorEvent>,
    ): Boolean {
        val now = clock.tick
        var ran = false
        actions.forEach { action ->
            val delay = action.delay
            if (delay == null) {
                if (perform(action, intents, local)) ran = true
            } else if (action.condition?.test(context) != false) {
                delayed += PendingAction(now + delay.ticks, action)
                ran = true
            }
        }
        return ran
    }

    private fun perform(
        action: Action,
        intents: MutableList<Intent>,
        local: MutableList<BehaviorEvent>,
    ): Boolean {
        if (action.condition?.test(context) == false) {
            return perform(action.otherwise, intents, local)
        }
        if (action.branches.isNotEmpty()) {
            return pickBranch(action.branches)?.let { perform(it.actions, intents, local) } ?: false
        }
        val self = action.targeter == null || action.targeter.name == "self"
        if (action.mechanic.name == "signal" && self) {
            val name = action.mechanic.args["name"] as? String
            if (name == null) {
                host.warn("signal without a name at ${action.source}")
            } else {
                // A signal to itself is an event of the other regions, in this same tick (R-BHV-14).
                local += BehaviorEvent("signal", mapOf("name" to name))
            }
            return name != null
        }
        if (!own(action.mechanic, local)) intents += Intent.Action(action.mechanic, action.targeter)
        return true
    }

    private fun pickBranch(branches: List<Branch>): Branch? {
        if (branches.size == 1) return branches.first()
        var roll = random.nextDouble() * branches.sumOf { it.weight }
        return branches.firstOrNull {
            roll -= it.weight
            roll < 0
        }
    }

    // `goto`, `cooldown` and `var` change the behavior itself; the parser refuses them another targeter.
    private fun own(
        call: Call,
        local: MutableList<BehaviorEvent>,
    ): Boolean {
        val args = call.args
        when (call.name) {
            "goto" -> {
                (args["state"] as? String)?.let { local += BehaviorEvent(GOTO, mapOf("state" to it)) }
            }

            "cooldown" -> {
                val path = args["state"] as? String
                val time = args["time"] as? Ticks
                if (path != null && time != null) closed[path] = clock.tick + time.ticks
            }

            "var" -> {
                (args["name"] as? String)?.let { name -> vars.change(name, args["set"] as? String, args["add"]) }
            }

            else -> {
                return false
            }
        }
        return true
    }

    private fun reactions(
        events: MutableList<BehaviorEvent>,
        intents: MutableList<Intent>,
        local: MutableList<BehaviorEvent>,
        receipt: EventReceipt?,
    ) {
        if (events.isEmpty()) return
        behavior.triggers.forEach { reaction ->
            if (events.any { matches(reaction.event, it) } && reaction.guard?.test(context) != false) {
                val ran = perform(reaction.actions, intents, local)
                if (ran && receipt != null && events.any { it === receipt.event } &&
                    matches(reaction.event, receipt.event)
                ) {
                    receipt.consume(events)
                }
            }
        }
    }

    private fun tickActions(intents: MutableList<Intent>) {
        val now = clock.tick
        regions.values.filter { it.waiting == null }.forEach { state ->
            state.chain.forEach { node ->
                node.state.onTick.forEachIndexed { index, timer ->
                    if (now < node.ticks[index]) return@forEachIndexed
                    node.ticks[index] = now + timer.every.ticks
                    perform(timer.actions, intents, pending)
                }
            }
        }
    }

    private fun delayedActions(intents: MutableList<Intent>) {
        val now = clock.tick
        val due = delayed.filter { it.at <= now }
        if (due.isEmpty()) return
        delayed.removeAll(due.toSet())
        due.forEach { perform(it.action, intents, pending) }
    }

    // ---- building, restoring, reloading ----

    private fun index(behavior: CompiledBehavior) {
        keys.clear()
        behavior.regions.forEach { region ->
            region.transitions.forEachIndexed { index, transition -> keys[transition] = "${region.name}#t$index" }
            region.interrupts.forEachIndexed { index, transition -> keys[transition] = "${region.name}#i$index" }

            fun walk(state: State) {
                state.transitions.forEachIndexed { index, transition -> keys[transition] = "${state.path}#t$index" }
                state.interrupts.forEachIndexed { index, transition -> keys[transition] = "${state.path}#i$index" }
                state.children.forEach(::walk)
            }
            region.states.forEach(::walk)
        }
    }

    private fun build(behavior: CompiledBehavior) {
        val now = clock.tick
        regions.clear()
        behavior.regions.forEach { region ->
            val state = RegionState(region, chainFor(region, region.initial.path, now).orEmpty())
            resetRegionAfter(state)
            chooseDueAfterEntry(state, state.chain, now)
            regions[region.name] = state
        }
    }

    private fun restore(snapshot: BehaviorSnapshot) {
        if (snapshot.behaviorId != behavior.id) {
            host.warn("the snapshot is of behavior ${snapshot.behaviorId}, the behavior is ${behavior.id}")
        }
        val now = clock.tick
        snapshot.regions.forEach { (name, nodes) ->
            val state = regions[name] ?: return@forEach
            val region = state.region
            val chain = restoreChain(region, nodes, now)
            if (chain == null) {
                host.warn("the snapshot of region $name does not fit the graph: it starts at ${region.initial.path}")
                return@forEach
            }
            state.chain = chain
            state.chooseDue.clear()
            chooseDueAfterEntry(state, chain, now)
            resetRegionAfter(state)
            snapshot.entering[name]?.let { resume(state, it) }
        }
        snapshot.history.forEach { (path, child) ->
            if (validHistory(path, child)) history[path] = child
        }
        val known = keys.values.toSet()
        snapshot.conditions.forEach { if (it in known) conditions[it] = true }
    }

    private fun validHistory(
        path: String,
        child: String,
    ): Boolean =
        behavior.states[path]?.history != null &&
            child in behavior.states &&
            (child == path || child.startsWith("$path/"))

    // The second half of a transition that was waiting for an animation: it runs at the next tick.
    private fun resume(
        state: RegionState,
        entering: EnteringSnapshot,
    ) {
        val transition = keys.entries.firstOrNull { it.value == entering.transition }?.key
        val chain = state.chain
        val common = entering.common.coerceIn(0, chain.size)
        val move = Move(leafPath(state), transition?.actions.orEmpty(), transition = transition)
        state.waiting = Waiting(clock.tick, move, chain, common)
    }

    private fun restoreChain(
        region: Region,
        nodes: List<NodeSnapshot>,
        now: Long,
    ): List<ActiveNode>? {
        if (nodes.isEmpty()) return null
        val result = ArrayList<ActiveNode>(nodes.size)
        nodes.forEachIndexed { index, snapshot ->
            val state = behavior.states[snapshot.path] ?: return null
            if (index == 0) {
                if (state.parentPath != null || region.states.none { it.path == state.path }) return null
            } else if (state.parentPath != nodes[index - 1].path) {
                return null
            }
            result += restored(state, snapshot, now)
        }
        if (result
                .last()
                .state.children
                .isEmpty()
        ) {
            return result
        }
        // A snapshot may stop at a composite state: entering it goes on to its `initial`, as always (R-BHV-04).
        val below = chainFor(region, result.last().state.path, now) ?: return null
        return result + below.drop(result.size)
    }

    private fun restored(
        state: State,
        snapshot: NodeSnapshot,
        now: Long,
    ): ActiveNode {
        val enteredAt = now - snapshot.enteredAgo.coerceAtLeast(0)
        val after = ArrayList<Long>()
        afterTransitions(state).forEachIndexed { index, transition ->
            val trigger = transition.trigger as Trigger.After
            after += snapshot.afterIn.getOrNull(index)?.let { now + it } ?: (enteredAt + pick(trigger.ticks))
        }
        val ticks =
            state.onTick
                .mapIndexed { index, timer ->
                    snapshot.ticksIn.getOrNull(index)?.let { now + it } ?: (enteredAt + timer.every.ticks)
                }.toMutableList()
        return ActiveNode(state, enteredAt, after, ticks)
    }

    private fun chainFor(
        region: Region,
        path: String,
        now: Long,
    ): List<ActiveNode>? = statesFor(region, path)?.map { node(it, now) }

    // The states that entering [path] activates, from the top of [region] down to a leaf. No timer is rolled, so
    // probing a transition that does not fire costs nothing and does not move the random stream.
    private fun statesFor(
        region: Region,
        path: String,
    ): List<State>? {
        val state = behavior.states[path] ?: return null
        val up = ArrayList<State>()
        var cursor: State? = state
        while (cursor != null) {
            up += cursor
            cursor = cursor.parentPath?.let(behavior.states::get)
        }
        up.reverse()
        if (up.first().parentPath != null || region.states.none { it.path == up.first().path }) return null
        val down = ArrayList<State>()
        var leaf = state
        var guard = 0
        while (leaf.children.isNotEmpty() && guard++ <= behavior.states.size) {
            leaf = leaf.initial ?: break
            down += leaf
        }
        return up + down
    }

    private fun node(
        state: State,
        now: Long,
    ): ActiveNode {
        val after = afterTransitions(state).map { now + pick((it.trigger as Trigger.After).ticks) }.toMutableList()
        val ticks = state.onTick.map { now + it.every.ticks }.toMutableList()
        return ActiveNode(state, now, after, ticks)
    }

    private fun afterTransitions(state: State): List<Transition> =
        (state.transitions + state.interrupts).filter { it.trigger is Trigger.After }

    private fun deadline(
        state: RegionState,
        transition: Transition,
    ): Long {
        behavior.regions.forEach { region ->
            if (region.transitions.any { it === transition } || region.interrupts.any { it === transition }) {
                return state.after.getOrDefault(transition, Long.MAX_VALUE)
            }
        }
        state.chain.forEach { node ->
            val index = afterTransitions(node.state).indexOfFirst { it === transition }
            if (index >= 0) return node.after.getOrElse(index) { Long.MAX_VALUE }
        }
        return Long.MAX_VALUE
    }

    private fun carry(
        previous: List<ActiveNode>?,
        chain: List<ActiveNode>,
    ) {
        if (previous == null) return
        chain.forEach { node ->
            val old = previous.firstOrNull { it.state.path == node.state.path } ?: return@forEach
            node.enteredAt = old.enteredAt
            old.after.forEachIndexed { index, deadline -> if (index < node.after.size) node.after[index] = deadline }
            old.ticks.forEachIndexed { index, deadline -> if (index < node.ticks.size) node.ticks[index] = deadline }
        }
    }

    private fun pick(range: ValueRange<Ticks>): Long {
        val span = range.to.ticks - range.from.ticks
        return if (span <= 0) {
            range.from.ticks
        } else {
            range.from.ticks + (random.nextDouble() * (span + 1)).toLong().coerceAtMost(span)
        }
    }

    private fun common(
        old: List<ActiveNode>,
        moved: List<ActiveNode>,
    ): Int {
        var same = 0
        while (same < old.size && same < moved.size && old[same].state.path == moved[same].state.path) same++
        return same
    }

    private fun leafPath(state: RegionState): String =
        state.chain
            .last()
            .state.path

    private fun inside(
        prefix: String,
        path: String,
    ): Boolean = path == prefix || path.startsWith("$prefix/")

    private fun matches(
        call: Call,
        event: BehaviorEvent,
    ): Boolean {
        if (call.name != event.name) return false
        return call.args.all { (key, value) ->
            val found = event.args[key] ?: return@all false
            same(value, found)
        }
    }

    private fun same(
        left: Any?,
        right: Any?,
    ): Boolean = if (left is Number && right is Number) left.toDouble() == right.toDouble() else left == right

    // ---- read-only view of the animal for expressions ----

    private inner class Values : ConditionContext {
        override val random: RandomSource get() = this@BehaviorRuntime.random

        override fun value(
            name: String,
            args: List<Any>,
        ): Any? =
            when (name) {
                "activity" -> {
                    top("activity")
                }

                "mood" -> {
                    top("mood")
                }

                "posture" -> {
                    top("posture")
                }

                "state_time" -> {
                    val state = regions["activity"] ?: regions.values.firstOrNull() ?: return null
                    (clock.tick - state.chain.last().enteredAt).toDouble()
                }

                "var" -> {
                    vars.get(args.first() as String)
                }

                "has_tag" -> {
                    val tag = (args.first() as String).removePrefix("#")
                    regions.values.any { state -> state.chain.any { tag in it.state.tags } }
                }

                else -> {
                    host.value(name, args)
                }
            }

        private fun top(region: String): String? {
            val state = regions[region] ?: return null
            return state.chain
                .first()
                .state.name
        }
    }
}
