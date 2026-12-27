package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.BehaviorStateType
import dev.roxandi.manimals.api.BehaviorStatus
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Herd
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.NavigationLimits
import dev.roxandi.manimals.api.PetCommandExecution
import dev.roxandi.manimals.api.Registry
import dev.roxandi.manimals.api.providers.CropProvider
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.PlaceholderProvider
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.api.providers.SeasonProvider
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.content.Tags
import dev.roxandi.manimals.core.feeding.Feeding
import dev.roxandi.manimals.core.placeholder.UnknownPlaceholders
import dev.roxandi.manimals.core.population.PopulationDirector
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.stations.Stations
import dev.roxandi.manimals.core.time.Phase
import dev.roxandi.manimals.core.time.RuntimeTimings
import dev.roxandi.manimals.core.time.measure
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.behavior.CompiledBehavior
import dev.roxandi.manimals.engine.behavior.Intent
import dev.roxandi.manimals.engine.time.GameClock
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs the behaviors of the loaded animals: every `behavior.period` an animal looks at the world on its thread,
 * decides away from it and applies the decision on its thread again.
 */
@Suppress("LongParameterList", "TooManyFunctions")
public class Behaviors(
    private val content: () -> Map<NamespacedId, CompiledBehavior>,
    /** The graph of a stage of a species, when the stage adds behavior templates (P3-01). */
    private val stageContent: () -> Map<NamespacedId, Map<String, CompiledBehavior>> = { emptyMap() },
    private val settings: () -> BehaviorSettings,
    states: Registry<BehaviorStateType>,
    private val clock: GameClock,
    private val scheduler: AnimalScheduler,
    private val effects: BehaviorEffects,
    private val items: () -> ItemProviders,
    private val tags: () -> Tags,
    /** The placeholders of another plugin for `papi()`; the core's own leaves them as they are. */
    private val placeholders: () -> PlaceholderProvider = { UnknownPlaceholders },
    /** What an animal eats and what a mouthful gives (R-PRD-01, R-PRD-02); null when feeding is off. */
    private val feeding: () -> Feeding? = { null },
    /** The index of the stations the targeters and goals look in (R-STN-01); null when there is none. */
    private val stations: () -> Stations? = { null },
    /** The season and the temperature of a world; null without a `SeasonProvider` (R-BRG-02). */
    private val seasons: () -> SeasonProvider? = { null },
    /** What the regions allow; null without a protection bridge (R-BRG-04). */
    private val protection: () -> ProtectionProvider? = { null },
    /** The plantings of the crop bridge (R-BRG-05); null without the bridge. */
    private val crops: () -> CropProvider? = { null },
    /** The owner and the trust of an animal (R-TAME-06); null for a wild one. */
    private val bond: (Entity) -> Bond? = { null },
    private val herd: () -> Herd? = { null },
    private val homes: () -> dev.roxandi.manimals.api.Homes? = { null },
    private val log: (String) -> Unit,
) {
    private val brains = ConcurrentHashMap<UUID, Brain>()
    internal var timings: RuntimeTimings? = null
    private val simplified = linkedSetOf<Brain>()
    private val steering = setOf("wander", "follow", "flee", "move_to")

    private val warned = ConcurrentHashMap.newKeySet<String>()

    /** The species of any loaded animal, with or without a behavior; set by whoever keeps the animals. */
    internal var speciesOf: (Entity) -> CompiledSpecies? = { null }
    internal var herdMember: (Entity) -> Boolean = { false }
    internal var current: (Brain) -> Individual = { it.animal }

    private val collector =
        WorldSnapshotCollector(
            { type -> settings().vanillaTags[type].orEmpty() + tags().ofEntity(type) },
            { speciesOf(it) },
            { items().refOf(it)?.toString() },
            seasons,
            bond,
            protection,
        )

    private val targeters =
        Targeters(
            { speciesOf(it) },
            settings,
            stations,
            crops,
            protection,
            { bond(it.body)?.owner },
            { herdMember(it) },
            homes,
        ) { tags().ofEntity(it) }
    private val flocks = Flocks(::brain, targeters, scheduler, clock) { current(it) }
    private val applier =
        IntentApplier(
            targeters,
            effects,
            states,
            ::brain,
            scheduler,
            clock,
            ::warn,
            crops,
        )

    internal fun brain(entity: Entity): Brain? = brains[entity.uniqueId]?.takeIf { it.body === entity }

    internal fun population(
        director: PopulationDirector,
        paths: CarrierPaths,
    ) {
        targeters.population = director
        targeters.paths = paths
    }

    /** How many behaviors run now; a test uses it to see that a cancelled spawn has none. */
    internal fun running(): Int = brains.size

    private fun warn(message: String) {
        if (warned.add(message)) log(message)
    }

    /**
     * Gives the animal on [body] the behavior of its species, or keeps the one it has with the new content. Null when
     * the species has none. [born] says that the animal was never saved before.
     */
    @Suppress("ReturnCount")
    internal fun attach(
        body: Entity,
        animal: Individual,
        species: CompiledSpecies,
        born: Boolean,
        /** Keeps the data a behavior changed on the loaded animal. */
        update: (Individual) -> Unit = {},
    ): Brain? {
        val behavior = behaviorOf(species, animal.stage)
        val old = brain(body)
        if (behavior == null || body !is Mob) {
            old?.let(::detach)
            return null
        }
        if (old != null) {
            if (!scheduler.independentRegions) simplified.remove(old)
            if (old.carrier && old.movement != null) effects.halt(body)
            old.animal = animal
            old.species = species
            val previous = old.behavior
            old.rebind(behavior)
            flocks.remove(old)
            flocks.index(old)
            leaveChangedStates(old, previous)
            return old
        }
        val brain = Brain(body, animal, species, behavior, clock, settings, placeholders, ::warn, tags, feeding, update)
        brain.perceiveAt = clock.tick
        brain.inbox += BehaviorEvent(if (born) "spawn" else "load")
        if (!born && animal.behavior?.behaviorId == behavior.id && applier.interruptFollow(brain)) {
            effects.halt(body)
        }
        brains[body.uniqueId] = brain
        flocks.index(brain)
        if (!brain.carrier) {
            brain.release =
                effects.drive(body, { brain.awake && brain.movement != null }) {
                    if (brain.awake) applier.move(brain)
                }
        }
        return brain
    }

    private fun leaveChangedStates(
        brain: Brain,
        previous: CompiledBehavior,
    ) {
        if (brain.coded.isEmpty()) return
        val current = brain.behavior
        for (path in brain.coded.keys.toList()) {
            val before = previous.state(path)
            val after = current.state(path)
            if (before?.classId != after?.classId || before?.params != after?.params) applier.leave(brain, path)
        }
    }

    /** P3-01: the graph of the stage of [species] the animal is in, or the one of the species itself. */
    private fun behaviorOf(
        species: CompiledSpecies,
        stage: String?,
    ): CompiledBehavior? = stage?.let { stageContent()[species.id]?.get(it) } ?: content()[species.id]

    /** Forgets the behavior of an animal; call it on its thread. */
    internal fun detach(brain: Brain) {
        if (!brains.remove(brain.body.uniqueId, brain)) return
        flocks.remove(brain)
        brain.revision++
        if (!scheduler.independentRegions) simplified.remove(brain)
        if ((brain.carrier && brain.movement != null) || brain.homeOrder != null) effects.halt(brain.body)
        brain.finishCommand(PetCommandExecution.FAILED_STALE)
        brain.coded.keys
            .toList()
            .forEach { applier.leave(brain, it) }
        brain.release()
    }

    internal fun awake(
        brain: Brain,
        awake: Boolean,
    ) {
        if (brain.awake == awake) return
        brain.awake = awake
        if (awake) flocks.index(brain) else flocks.remove(brain)
        brain.revision++
        if (!awake) {
            brain.homeOrder = null
            if (!scheduler.independentRegions) simplified.remove(brain)
            brain.finishCommand(PetCommandExecution.FAILED_STALE)
            applier.interruptFollow(brain)
            effects.halt(brain.body)
        }
    }

    /** One server tick of one animal; call it on its thread. [full] is the level of detail of the animal now. */
    @Suppress("TooGenericExceptionCaught")
    internal fun tick(
        brain: Brain,
        full: Boolean = true,
    ) {
        if (!brain.awake || brains[brain.body.uniqueId] !== brain) return
        flocks.index(brain)
        brain.fullDetail = full
        if (full && !scheduler.independentRegions) simplified.remove(brain)
        if (brain.carrier && brain !in simplified) applier.move(brain)
        if (brain.deciding || brain.decidedAt == clock.tick) return
        brain.decidedAt = clock.tick
        brain.deciding = true
        try {
            val revision = brain.revision
            val events = timings.measure(Phase.PERCEPTION) { events(brain) }
            val conditions = brain.conditionsDue(clock.tick, full)
            scheduler.runAsync { think(brain, events, conditions, revision) }
        } catch (e: RuntimeException) {
            brain.finishCommand(PetCommandExecution.FAILED_ERROR)
            brain.deciding = false
            warn("MAnimals: cannot prepare behavior of ${brain.species.id}: $e")
        }
    }

    // Keep off-turn SIMPLE requests in the queue. Native and FULL bodies can request every tick.
    internal fun steeringTurns(): (UUID) -> Boolean {
        if (simplified.size <= NavigationLimits.STEPS) return { true }
        val due = simplified.take(NavigationLimits.STEPS).toSet()
        return { id ->
            val brain = brains[id]
            brain !in simplified || brain in due
        }
    }

    // Crowd decisions can be a second apart. Revalidate each steering step at server cadence.
    internal fun steerSimple(active: (UUID) -> Boolean) {
        for (brain in simplified.take(NavigationLimits.STEPS)) {
            if (!simplified.remove(brain) || !brain.steering()) continue
            simplified.add(brain)
            if (active(brain.animal.id)) applier.move(brain)
        }
    }

    private fun Brain.steering(): Boolean {
        val run = movement?.run ?: return false
        val moving = run.status == BehaviorStatus.RUNNING && run.call.name in steering
        return moving && awake && body.isValid
    }

    private fun track(brain: Brain) {
        if (scheduler.independentRegions || effects !is PaperEffects || !brain.carrier) return
        if (!brain.fullDetail && brain.steering()) simplified.add(brain) else simplified.remove(brain)
    }

    // Timers advance between world scans. An incoming event needs a fresh snapshot for its guards.
    private fun events(brain: Brain): List<BehaviorEvent> {
        val now = clock.tick
        if (brain.fullDetail && now < brain.perceiveAt && brain.inbox.isEmpty()) return emptyList()
        val events = brain.perceive(collector)
        if (now >= brain.perceiveAt) brain.perceiveAt = now + settings().period
        if ("herd" in brain.species.tags &&
            brain.animal.profile.allows("herd")
        ) {
            herd()?.let { flocks.update(brain, it, events) }
        }
        return events
    }

    @Suppress("TooGenericExceptionCaught")
    private fun think(
        brain: Brain,
        events: List<BehaviorEvent>,
        conditions: Boolean,
        revision: Long,
    ) {
        try {
            val (intents, active) = timings.measure(Phase.DECISION) { brain.decide(events, conditions, revision) }
            if (brain.trace) {
                val paths = active.mapValues { (_, chain) -> chain.lastOrNull()?.path }
                log("MAnimals: trace ${brain.animal.id} ${brain.species.id} $paths -> ${intents.map(::describe)}")
            }
            scheduler.runOnEntity(brain.body) {
                brain.deciding = false
                try {
                    val current = brain.awake && brain.revision == revision && brains[brain.body.uniqueId] === brain
                    if (current && brain.commit(events)) {
                        timings.measure(Phase.APPLY) { applier.apply(brain, intents, active) }
                        track(brain)
                    }
                } catch (e: RuntimeException) {
                    brain.finishCommand(PetCommandExecution.FAILED_ERROR, events)
                    warn("MAnimals: cannot apply behavior of ${brain.species.id}: $e")
                } finally {
                    brain.finishCommand(null, events)
                }
            }
        } catch (e: RuntimeException) {
            scheduler.runOnEntity(brain.body) {
                brain.deciding = false
                brain.finishCommand(PetCommandExecution.FAILED_ERROR, events)
            }
            warn("MAnimals: the behavior of ${brain.species.id} failed: $e")
        }
    }

    /** Delivers an event to the animal of [entity], if it has a behavior. */
    internal fun raise(
        entity: Entity,
        event: BehaviorEvent,
    ) {
        val brain = brain(entity) ?: return
        brain.inbox.add(event)
        if (event.name == "owner_leave" && applier.interruptFollow(brain)) effects.halt(brain.body)
    }

    private fun describe(intent: Intent): String =
        when (intent) {
            is Intent.Animation -> {
                "animation ${intent.name}${if (intent.once) " once" else ""}"
            }

            is Intent.Action -> {
                val target = intent.targeter?.let { " @${it.name}" }.orEmpty()
                "action ${intent.call.name}$target"
            }
        }

    /** [attacker] hurt the animal of [body]. */
    internal fun hurt(
        body: Entity,
        attacker: Entity?,
        by: String,
    ) {
        val brain = brain(body) ?: return
        if (attacker != null) {
            val memory = Memory(attacker, clock.tick + settings().threatMemory)
            brain.attacker = memory
            brain.threat = memory
        }
        brain.inbox += BehaviorEvent("damaged", mapOf("by" to by))
    }

    /** A thunder at a place: every animal near enough hears it. */
    internal fun thunder(
        world: UUID,
        x: Double,
        z: Double,
    ) {
        val reach = settings().hearingRadius
        // ponytail: every animal is asked; thunder is rare.
        brains.values.forEach { brain ->
            // The place of the last snapshot: the body belongs to another thread.
            val seen = brain.world ?: return@forEach
            if (seen.world != world) return@forEach
            val dx = seen.position.x - x
            val dz = seen.position.z - z
            if (dx * dx + dz * dz <= reach * reach) {
                brain.inbox += BehaviorEvent("sound", mapOf("type" to "thunder"))
            }
        }
    }
}
