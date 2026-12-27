package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.AnimalCommandAccepted
import dev.roxandi.manimals.api.AnimalCommandCompleted
import dev.roxandi.manimals.api.BehaviorState
import dev.roxandi.manimals.api.BehaviorStatus
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PetCommandExecution
import dev.roxandi.manimals.api.PetCommandFailure
import dev.roxandi.manimals.api.PetCommandResult
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.api.providers.PlaceholderProvider
import dev.roxandi.manimals.core.animal.Animator
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.isCarrier
import dev.roxandi.manimals.core.content.Tags
import dev.roxandi.manimals.core.feeding.Feeding
import dev.roxandi.manimals.core.feeding.Food
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.behavior.BehaviorHost
import dev.roxandi.manimals.engine.behavior.BehaviorRuntime
import dev.roxandi.manimals.engine.behavior.BehaviorSnapshot
import dev.roxandi.manimals.engine.behavior.CompiledBehavior
import dev.roxandi.manimals.engine.behavior.EventReceipt
import dev.roxandi.manimals.engine.behavior.Intent
import dev.roxandi.manimals.engine.behavior.State
import dev.roxandi.manimals.engine.emotion.EmotionState
import dev.roxandi.manimals.engine.emotion.Emotions
import dev.roxandi.manimals.engine.emotion.Personality
import dev.roxandi.manimals.engine.model.Pose
import dev.roxandi.manimals.engine.random.RandomSource
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.engine.time.GameClock
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue

// The random streams of an animal for its behavior and for its goals.
private const val BEHAVIOR_STREAM = 3L
private const val GOAL_STREAM = 4L

private const val ACTIVITY = "activity"
private const val MOOD = "mood"

// A character axis an older animal does not have.
private const val MIDDLE = 0.5

// A need is a satisfaction from 0 to 100.
private const val FULL_SATISFACTION = 100.0

// Server ticks between two looks at the `when` conditions of a full-detail animal (R-SIM-01).
private const val CONDITION_TICKS = 5L

internal class CommandTicket : PetCommandResult.Accepted(UUID.randomUUID()) {
    val finished = CompletableFuture<PetCommandExecution>()

    @Volatile
    override var execution = PetCommandExecution.PENDING
}

private class PendingCommand(
    val receipt: EventReceipt,
    val name: String,
    val player: UUID?,
    val valid: () -> Boolean,
    val ticket: CommandTicket = CommandTicket(),
) {
    var staged: BehaviorRuntime? = null
    var radius = 0.0
}

private fun commandEvent(name: String) = BehaviorEvent("command", mapOf("name" to name))

// The deepest goal in the first region with one, giving activity precedence.
internal fun Map<String, List<State>>.goalState(): State? {
    val ordered = entries.sortedBy { it.key != ACTIVITY }
    return ordered.firstNotNullOfOrNull { (_, chain) -> chain.lastOrNull { it.goal != null } }
}

/** Who hurt or scared an animal, and until when it remembers. */
internal class Memory(
    val entity: Entity,
    val until: Long,
)

/** The code of a `class:` state the animal is in. */
internal class Coded(
    val state: BehaviorState,
    var status: BehaviorStatus = BehaviorStatus.RUNNING,
)

/** What a state or a mechanic wants the body to do now. */
internal class Movement(
    val run: GoalRun,
    /** The path of the state for a `goal:`, the active leaf of `activity` for a mechanic. */
    val path: String,
    /** The tick the state was entered at: a state that is entered again starts its goal again. */
    val entered: Long = 0L,
)

/**
 * The behavior of one loaded animal. [decide] runs away from the server thread; everything else belongs to the
 * thread of [body]. The runtime itself is guarded, because a save may ask for its snapshot during a decision.
 */
@Suppress("TooManyFunctions")
internal class Brain(
    val body: Mob,
    @Volatile var animal: Individual,
    var species: CompiledSpecies,
    behavior: CompiledBehavior,
    private val clock: GameClock,
    val settings: () -> BehaviorSettings,
    /** The placeholders of another plugin for `papi()`. */
    private val placeholders: () -> PlaceholderProvider,
    private val log: (String) -> Unit,
    /** The tags of the current content, for `holding(#tag)`. */
    private val tags: () -> Tags,
    /** What an animal eats and what a mouthful gives (R-PRD-01, R-PRD-02). */
    private val feeding: () -> Feeding? = { null },
    /** Keeps the changed data of [animal] on the loaded animal. */
    private val update: (Individual) -> Unit = {},
) : BehaviorHost {
    var permits: (ProfileAction, org.bukkit.Location) -> Boolean = { _, _ -> true }
    var policyCurrent: () -> Boolean = { true }

    fun edits(at: org.bukkit.Location): Boolean =
        animal.profile.forage == dev.roxandi.manimals.api.ForagePolicy.FULL &&
            permits(ProfileAction.EDIT, body.location) && permits(ProfileAction.EDIT, at)

    @Volatile
    var animator: Animator? = null
    var profile: dev.roxandi.manimals.core.animal.ProfilePlayer? = null

    fun playOnce(
        now: Long,
        name: String,
    ) {
        profile?.once(now, name) ?: animator?.once(now, name)
    }

    /** What the animal saw last; the decision reads it. */
    @Volatile
    var world: WorldSnapshot? = null

    /** Signals, damage and the like; anything may add to it. */
    val inbox = ConcurrentLinkedQueue<BehaviorEvent>()

    val random: RandomSource = SeededRandom(animal.seed).stream(GOAL_STREAM)

    private val lock = Any()

    @Volatile
    private var command: PendingCommand? = null

    // A saved go_home state carries no authority to resume a previous owner's order.
    var homeOrder: (() -> Boolean)? = null

    fun handlesCommand(name: String): Boolean =
        synchronized(lock) { command == null && runtime.handles(commandEvent(name)) }

    fun enqueueCommand(
        name: String,
        player: UUID?,
        valid: () -> Boolean,
    ): PetCommandResult =
        synchronized(lock) {
            val event = commandEvent(name)
            if (command != null) return PetCommandResult.Rejected(PetCommandFailure.BUSY)
            if (!runtime.handles(event)) return PetCommandResult.Rejected(PetCommandFailure.UNHANDLED)
            val pending = PendingCommand(EventReceipt(event), name, player, valid)
            command = pending
            inbox += event
            pending.ticket
        }.also { AnimalCommandAccepted(animal.id, it.commandId, name, player).callEvent() }

    fun finishCommand(
        result: PetCommandExecution?,
        events: List<BehaviorEvent>? = null,
    ) {
        val completed =
            synchronized(lock) {
                val pending = command ?: return
                val event = pending.receipt.event
                if (events != null && events.none { it === event }) return
                if (events == null) inbox.removeIf { it === event }
                if (pending.ticket.execution == PetCommandExecution.PENDING) {
                    pending.ticket.execution = result ?: PetCommandExecution.FAILED_STALE
                }
                command = null
                pending
            }
        val ticket = completed.ticket
        AnimalCommandCompleted(
            animal.id,
            ticket.commandId,
            completed.name,
            completed.player,
            ticket.execution,
        ).callEvent()
        ticket.finished.complete(ticket.execution)
    }

    private var runtime =
        BehaviorRuntime(
            behavior,
            clock,
            SeededRandom(animal.seed).stream(BEHAVIOR_STREAM),
            this,
            animal.behavior?.takeIf { it.behaviorId == behavior.id },
        ) { settings().forcePriority }

    private var subscribed = behavior.events()
    private var graphStage = animal.stage

    // How far the next snapshot looks; grows with the searches the expressions ask for.
    @Volatile
    private var radius = eventRadius()

    private val near = HashSet<Map<String, Any>>()

    @Volatile
    var deciding = false

    @Volatile
    var revision = 0L

    var awake = true
    var fullDetail = true
    private var replacements = emptyMap<String, String>()

    var decidedAt = Long.MIN_VALUE
    var perceiveAt = 0L

    // The next tick at which the `when` conditions of a full-detail animal may be looked at (R-SIM-01).
    private var conditionsAt = 0L

    var attacker: Memory? = null
    var threat: Memory? = null
    var leader: Mob? = null
    var flock: Flock? = null

    /** The tick each active state was entered at by path, as of the last decision. */
    @Volatile
    var entered: Map<String, Long> = emptyMap()

    /** The movement of the active state, and the one a mechanic put over it. */
    var goal: Movement? = null
    var order: Movement? = null

    /** Takes the AI goal of the body away. */
    var release: () -> Unit = {}

    /** The code states that are active, by path. */
    val coded = LinkedHashMap<String, Coded>()

    // The leading emotion the mood region was last sent to; null before the first decision and after a reload.
    @Volatile
    private var mood: String? = null

    val movement: Movement? get() = order ?: goal

    /** A carrier has no AI of its own, so its movement is ticked by the plugin. */
    val carrier: Boolean = body.isCarrier

    val behavior: CompiledBehavior get() = synchronized(lock) { runtime.behavior }

    fun snapshot(): BehaviorSnapshot = synchronized(lock) { runtime.snapshot() }

    private fun activeStates() = runtime.behavior.regions.associate { it.name to runtime.activeStates(it.name) }

    private fun entryTicks() = buildMap { runtime.behavior.regions.forEach { putAll(runtime.entryTicks(it.name)) } }

    // A snapshot can retain a follow state even when its movement has not been applied yet.
    fun activeOwnerFollow(): Pair<State, Long>? =
        synchronized(lock) {
            val state = activeStates().goalState() ?: return null
            val goal = checkNotNull(state.goal)
            if (!goal.targetsOwner()) return null
            state to entryTicks().getValue(state.path)
        }

    fun rebind(behavior: CompiledBehavior) {
        homeOrder = null
        synchronized(lock) {
            revision++
            val stageChanged = graphStage != animal.stage
            graphStage = animal.stage
            if (runtime.behavior === behavior) return@synchronized
            val previous = runtime.behavior
            runtime.rebind(behavior)
            if (stageChanged) {
                for (region in behavior.regions) {
                    val old = previous.regions.find { it.name == region.name }?.initial
                    if (old != null && old.path != region.initial.path && runtime.activePath(region.name) == old.path) {
                        runtime.goto(region.name, region.initial.name)
                    }
                }
            }
            subscribed = behavior.events()
            mood = null
            perceiveAt = clock.tick
            near.clear()
            radius = eventRadius()
        }
        finishCommand(PetCommandExecution.FAILED_STALE)
    }

    /** The radius, the events and the snapshot of one decision; call it on the thread of [body]. */
    fun perceive(collector: WorldSnapshotCollector): MutableList<BehaviorEvent> {
        val previous = world
        val current = collector.collect(body, radius)
        val keys = behavior.placeholders
        if (keys.isNotEmpty()) {
            val rider = body.passengers.filterIsInstance<Player>().firstOrNull()
            val provider = placeholders()
            replacements = keys.associateWith { provider.replace(it, rider) }
        }
        world = current
        val events = ArrayList<BehaviorEvent>()
        val pending = command
        if (pending != null && !pending.valid() && command === pending) {
            finishCommand(PetCommandExecution.FAILED_STALE)
        }
        // A listener can submit another command. Leave it for the next validation pass.
        if (command == null || command === pending) {
            while (true) events += inbox.poll() ?: break
        }
        events += worldEvents(previous, current, subscribed, near, settings().lowHealth)
        return events
    }

    /** One tick of the behavior: what to do, and the active states of every region. */
    fun decide(
        events: List<BehaviorEvent>,
        checkConditions: Boolean,
        expected: Long = revision,
    ): Pair<List<Intent>, Map<String, List<State>>> =
        synchronized(lock) {
            if (revision != expected) return emptyList<Intent>() to emptyMap()
            if (runtime.behavior.regions.any { it.name == MOOD }) {
                val leading = leading()
                if (leading != mood) {
                    mood = leading
                    // An emotion without a state of its own must not leave the mood of an earlier one.
                    if (!runtime.goto(MOOD, leading)) runtime.goto(MOOD, "calm")
                }
            }
            val tracked = command?.takeIf { pending -> events.any { it === pending.receipt.event } }
            if (tracked != null) return stage(tracked, events, checkConditions)
            val intents = runtime.tick(events, checkConditions)
            entered = entryTicks()
            intents to activeStates()
        }

    private fun stage(
        tracked: PendingCommand,
        events: List<BehaviorEvent>,
        checkConditions: Boolean,
    ): Pair<List<Intent>, Map<String, List<State>>> {
        val before = radius
        try {
            val (next, intents) = runtime.stage(events, checkConditions, tracked.receipt)
            tracked.staged = next
            tracked.radius = radius
            return intents to next.behavior.regions.associate { it.name to next.activeStates(it.name) }
        } finally {
            radius = before
        }
    }

    /** Recheck the submitting session on the entity thread, before publishing any part of the decision. */
    fun commit(events: List<BehaviorEvent>): Boolean {
        val tracked = command?.takeIf { it.staged != null } ?: return true
        val authorized = tracked.valid() && command === tracked
        if (!authorized) {
            events.filterTo(inbox) { it !== tracked.receipt.event }
            finishCommand(PetCommandExecution.FAILED_STALE, events)
        } else {
            synchronized(lock) {
                runtime = checkNotNull(tracked.staged)
                entered = entryTicks()
                radius = tracked.radius
                tracked.staged = null
                tracked.ticket.execution =
                    if (tracked.receipt.handled) PetCommandExecution.EXECUTED else PetCommandExecution.FAILED_IGNORED
                if (tracked.receipt.handled) homeOrder = tracked.valid.takeIf { tracked.name == "home" }
            }
        }
        return authorized
    }

    /** Adds [amount] to the emotion [type], which the `emotion` mechanic and a behavior do (R-EMO-03). */
    fun addEmotion(
        type: String,
        amount: Double,
        now: Long,
    ) {
        if (!settings().emotionsEnabled || !animal.profile.allows("emotions")) return
        synchronized(lock) {
            val next =
                Emotions(settings().mood)
                    .add(EmotionState(animal.emotions, animal.emotionsAt), type, amount, now)
            animal = animal.copy(emotions = next.strengths, emotionsAt = next.at)
            update(animal)
        }
    }

    /** Adds [amount] to the satisfaction of need [type], kept in 0…100, as the `need` mechanic does (R-NEED-02). */
    fun addNeed(
        type: String,
        amount: Double,
    ) {
        synchronized(lock) {
            val id = needId(type) ?: return
            val current = animal.needs[id] ?: return
            animal = animal.copy(needs = animal.needs + (id to (current + amount).coerceIn(0.0, FULL_SATISFACTION)))
            update(animal)
        }
    }

    /** The food [stack] is for this animal, or null when it is not in its diet (R-PRD-01). */
    fun food(stack: ItemStack): Food? = feeding()?.food(species, stack)

    val feedingEnabled get() = animal.profile.allows("feeding") && feeding() != null

    /** The mouthful of [block], or null when the species eats nothing (R-PRD-01). */
    fun grass(block: String): Food? = feeding()?.grass(species, block)

    /** Gives the animal the satisfaction and the weight of [food] and tells its behavior with `fed` (R-PRD-02). */
    fun feed(food: Food): Boolean = feeding()?.feed(animal, food) ?: false

    /** R-STN-02: a drink restores the thirst of an animal that has it. */
    fun drink(quality: Int): Boolean = feeding()?.drink(animal, species, quality) ?: false

    /** Moves a region to [state] now, as the `goto` mechanic does; `/ma behavior set` uses it. */
    fun goto(
        region: String,
        state: String,
    ): Boolean =
        synchronized(lock) {
            command?.staged?.goto(region, state)
            runtime.goto(region, state)
        }

    /** Delivers [event] to the next decision; `/ma behavior emit` uses it. */
    fun emit(event: BehaviorEvent) {
        inbox += event
    }

    /** The scores of the last utility choice, by state path. */
    fun chooseScores(): Map<String, Double> = synchronized(lock) { runtime.chooseScores() }

    /** Writes every decision to the log; `/ma behavior trace` toggles it. */
    @Volatile
    var trace: Boolean = false

    /** What the active states say about the animation. */
    fun pose(states: Map<String, List<State>>): Pose {
        val activity = states[ACTIVITY].orEmpty()
        return Pose(
            animation = activity.lastOrNull { it.animation != null }?.animation,
            mood = states[MOOD]?.firstOrNull()?.name,
            idleVariants = activity.lastOrNull()?.animationVariants.orEmpty(),
        )
    }

    /** The active leaf of `activity`, which ends what a mechanic ordered. */
    fun activityPath(states: Map<String, List<State>>): String = states[ACTIVITY]?.lastOrNull()?.path.orEmpty()

    fun variable(name: String): Any? = synchronized(lock) { runtime.varValue(name) }

    // ---- what expressions read ----

    override fun value(
        name: String,
        args: List<Any>,
    ): Any? =
        when {
            // The placeholders of another plugin (R-EXP-02); they see the rider of the animal, or no player.
            name == "papi" -> (args.firstOrNull() as? String)?.let { replacements[it] ?: it }

            else -> world?.let { read(it, name, args) }
        }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun read(
        seen: WorldSnapshot,
        name: String,
        args: List<Any>,
    ): Any? =
        when (name) {
            "night" -> {
                seen.night
            }

            "time" -> {
                seen.time.toDouble()
            }

            "weather" -> {
                seen.weather
            }

            "season" -> {
                seen.season
            }

            "temperature" -> {
                seen.temperature
            }

            "biome" -> {
                seen.biome
            }

            "block_below" -> {
                seen.blockBelow
            }

            "light" -> {
                seen.light.toDouble()
            }

            "sheltered" -> {
                seen.sheltered
            }

            "in_water" -> {
                seen.inWater
            }

            "ridden" -> {
                seen.ridden
            }

            "age" -> {
                animal.loadedTicks.toDouble()
            }

            // The life stage of the animal (R-LIFE-01); P3-01 ties the behavior templates to it.
            "stage" -> {
                animal.stage
            }

            "gene" -> {
                (animal.genes[args.first()] as? Gene.Number)?.value
            }

            // R-GEN-04: a trait is 1 when the animal has it, 0 otherwise.
            "trait" -> {
                if (args.first() as String in animal.traits) 1.0 else 0.0
            }

            "near" -> {
                near(seen, args)
            }

            "holding" -> {
                holding(seen, args)
            }

            // The axes of the character (R-PERS-04) and the strength of an emotion at this tick (R-EMO-01).
            in Personality.AXES -> {
                personality(name)
            }

            "emotion" -> {
                emotion(args.first() as String)
            }

            "owner_online" -> {
                seen.owner != null
            }

            "region" -> {
                (args.first() as? String) in seen.regions
            }

            "region_flag" -> {
                flagName(args.first() as? String) !in seen.deniedFlags
            }

            "owner_near" -> {
                seen.ownerDistance?.let { it <= limited(args.first()) }
                    ?: false.also { limited(args.first()) }
            }

            // R-TAME-06: how much the animal trusts its owner, 0..100.
            "trust" -> {
                seen.trust
            }

            // How sharp the need is: 1 is critical, 0 is fully satisfied (R-EXP-02). A need the animal does not
            // track counts as satisfied, so choices that use it keep working.
            "need" -> {
                need(args.first() as String)
            }

            else -> {
                null.also { warn("\"$name\" has no value yet: conditions that use it do not work") }
            }
        }

    override fun warn(message: String) {
        log("MAnimals: ${species.id}: $message")
    }

    override fun animationWait(name: String): Long = animator?.waitFor(name) ?: 0

    // An axis that was not rolled for an older animal is the middle of the scale.
    private fun personality(axis: String): Double = animal.personality[axis] ?: MIDDLE

    // A need is a satisfaction 0…100; an animal without it is not hungry for it.
    private fun need(name: String): Double {
        val satisfaction = needId(name)?.let { animal.needs[it] } ?: return 0.0
        return 1.0 - satisfaction.coerceIn(0.0, FULL_SATISFACTION) / FULL_SATISFACTION
    }

    private fun needId(name: String): NamespacedId? =
        NamespacedId.parse(if (':' in name) name else "${NamespacedId.DEFAULT_NAMESPACE}:$name")

    private fun emotion(type: String): Double =
        Emotions(settings().mood).strength(EmotionState(animal.emotions, animal.emotionsAt), type, clock.tick)

    private fun leading(): String =
        Emotions(settings().mood)
            .leading(EmotionState(animal.emotions, animal.emotionsAt), personality("bravery"), clock.tick)

    private fun near(
        seen: WorldSnapshot,
        args: List<Any>,
    ): Boolean {
        val target = args.first() as String
        val reach = limited(args[1])
        // The snapshot may have been taken for a smaller search; the next one is wide enough.
        if (reach > radius) radius = reach
        return seen.neighbors.any { it.distance <= reach && it.matches(target) }
    }

    // A player around holds the item, or an item of the tag. The snapshot of this tick may be too narrow; the next
    // one is taken at the full reach.
    private fun holding(
        seen: WorldSnapshot,
        args: List<Any>,
    ): Boolean {
        val asked = args.first() as String
        val wanted =
            if (asked.startsWith("#")) {
                tags().items[asked.removePrefix("#")].orEmpty()
            } else {
                setOf((ItemRef.parse(asked) ?: ItemRef("minecraft", asked)).toString())
            }
        if (radius < settings().maxRadius) radius = settings().maxRadius
        return wanted.isNotEmpty() && seen.held.any { it in wanted }
    }

    // TODO(Q-45): a radius over the limit is cut to it with a warning.
    private fun limited(value: Any): Double {
        val asked = (value as Number).toDouble()
        val max = settings().maxRadius
        if (asked > max) log("MAnimals: a search of $asked blocks is cut to behavior.max_radius ($max)")
        return asked.coerceAtMost(max)
    }

    private fun eventRadius(): Double {
        val asked = subscribed.mapNotNull { it.args["r"] as? Number }.maxOfOrNull { it.toDouble() } ?: 0.0
        return asked.coerceAtMost(settings().maxRadius)
    }

    /**
     * Whether a decision at [now] looks at the `when` conditions. At full detail they are looked at once in
     * [CONDITION_TICKS] ticks (R-SIM-01); a simplified animal looks at them at every decision.
     */
    fun conditionsDue(
        now: Long,
        full: Boolean,
    ): Boolean {
        val due = !full || now >= conditionsAt
        if (full && due) conditionsAt = now + CONDITION_TICKS
        return due
    }
}

// `region_flag(ride)` and `region_flag(manimals-ride)` name the same flag.
private fun flagName(name: String?): String =
    name.orEmpty().let { if (it.startsWith("manimals-")) it else "manimals-$it" }
