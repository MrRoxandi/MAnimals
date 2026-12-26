package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.OwnershipLifecycle
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.core.behavior.Behaviors
import dev.roxandi.manimals.core.behavior.Brain
import dev.roxandi.manimals.core.behavior.local
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.scheduler.nearbyPlayers
import dev.roxandi.manimals.core.simulation.LodSettings
import dev.roxandi.manimals.core.simulation.SimulationSettings
import dev.roxandi.manimals.core.simulation.TickQueue
import dev.roxandi.manimals.core.time.NanoClock
import dev.roxandi.manimals.core.time.SystemNanoClock
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.emotion.MoodSettings
import dev.roxandi.manimals.engine.emotion.Personality
import dev.roxandi.manimals.engine.life.FeedBonus
import dev.roxandi.manimals.engine.life.Growth
import dev.roxandi.manimals.engine.life.StageAge
import dev.roxandi.manimals.engine.time.GameClock
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.hypot

private const val NANOS_PER_MILLI = 1_000_000.0

// The behavior event of R-LIFE-01 when an animal moves to its next stage.
private const val STAGE_CHANGE = "stage_change"
private const val SAVES_PER_TICK = 8
internal const val ANIMATION_PERIOD = 2L

/** One loaded entity with an individual. */
private class LiveAnimal(
    val body: Entity,
    /** As saved: numbers are not limited to the bounds of the species. */
    var data: Individual,
    var simulatedAt: Long,
    var flushedAt: Long,
) {
    /** The tick from which the loaded time is not yet in [data]; null while the animal is frozen. */
    var since: Long? = null

    /** What plays the animations of the drawn model; null while there is none. */
    @Volatile
    var animator: Animator? = null

    @Volatile
    var profile: ProfilePlayer? = null

    /** What runs the behavior of the animal; null when it has none. */
    @Volatile
    var brain: Brain? = null

    // A catch-up can emit events before the graph of the resulting stage is attached.
    var loading: MutableList<BehaviorEvent>? = null

    /** The stages of the species of this animal (R-LIFE-01); set when the body is drawn. */
    @Volatile
    var growth: Growth? = null

    /** The animal was never saved: it is new in the world. */
    var born = data.seenAt == null

    // Death is synchronous inside damage(), but removal from the world can come later.
    var finished = false
    var turnFailed = false

    /** The level of detail from the last look at the players near the animal (R-SIM-01…03). */
    @Volatile
    var lod: Lod = Lod.FULL

    // The global selector must not build a backlog while a region lags behind.
    @Volatile
    var pending = false

    @Volatile
    var animationPending = false

    /** The tick of the last sleeping work, which comes once in `sleeping_every` ticks (R-SIM-03). */
    var worked: Long? = null

    /** The tick of the last look for the players near the animal, which sets [lod]. */
    var lookedAt: Long? = null

    /** The place of the body at the last turn; the next one takes the speed of the animal from it (R-NEED-01). */
    var lastX: Double? = null

    var lastZ: Double = 0.0

    fun at(tick: Long): Individual =
        since?.takeUnless { it == tick }?.let { data.copy(loadedTicks = data.loadedTicks + tick - it) } ?: data

    /** Writes the animal on its body; a frozen one has nothing new and is left alone. */
    fun save(
        codec: IndividualCodec,
        tick: Long,
    ) {
        if (since == null || finished) return
        data = at(tick).copy(seenAt = tick, behavior = brain?.snapshot() ?: data.behavior)
        since = tick
        codec.write(body.persistentDataContainer, data)
    }
}

/** Reads individuals and their species; what cannot be used is reported once. */
private class AnimalReader(
    private val species: Species,
    private val codec: IndividualCodec,
    private val log: (String) -> Unit,
) {
    // What was warned about already: species ids and the ids of entities with unreadable data.
    private val warned = ConcurrentHashMap.newKeySet<Any>()

    fun spec(data: Individual): CompiledSpecies? {
        val id = data.species
        val spec = species.get(id)
        if (spec != null) {
            warned.remove(id)
        } else if (warned.add(id)) {
            log("MAnimals: there is no species $id; its animals are frozen until it returns")
        }
        return spec
    }

    fun read(entity: Entity): Individual? =
        try {
            codec.read(entity.persistentDataContainer)
        } catch (e: IllegalArgumentException) {
            if (warned.add(entity.uniqueId)) {
                log("MAnimals: the data of entity ${entity.uniqueId} is left as it is: ${e.message}")
            }
            null
        }
}

/**
 * Keeps the loaded animals in memory: [bind] reads one from its entity, [release] saves and forgets it, and
 * [think] spreads periodic saves across budgeted turns. An entity without the saved data is not an animal. An
 * animal whose species left the content is frozen: the data stays, its time stops, a warning is logged once, and it
 * lives again when the species returns. A kept animal wears the model of its species.
 */
@Suppress("TooManyFunctions")
public class AnimalBinder(
    species: Species,
    private val codec: IndividualCodec,
    private val goals: GoalController,
    private val clock: GameClock,
    private val scheduler: AnimalScheduler,
    private val flushPeriod: () -> Long,
    private val log: (String) -> Unit,
    private val appearance: Appearance = Appearance({ null }, log = log),
    private val mood: () -> MoodSettings = { MoodSettings() },
    private val behaviors: Behaviors? = null,
    private val simulation: () -> SimulationSettings = { SimulationSettings() },
    private val modules: () -> List<AnimalModule> = { emptyList() },
    private val axes: () -> Collection<String> = { Personality.AXES },
    /** R-STN-03: the dirt that a turn of an animal adds to the home station near it. */
    private val onTurn: (Entity, Long) -> Unit = { _, _ -> },
    /** An animal died: whatever the core keeps for its body is dropped. */
    private val onDeath: (Entity) -> Unit = {},
    /** The season of the world of an animal, one of `Seasons.ALL`; null without a `SeasonProvider` (R-BRG-02). */
    private val seasonOf: (Entity) -> String? = { null },
    private val nanos: NanoClock = SystemNanoClock(),
    private val enabled: (String) -> Boolean = { true },
    private val storing: (UUID) -> Boolean = { false },
) : Animals {
    private val live = ConcurrentHashMap<UUID, LiveAnimal>()

    // The loaded animals by the id of the animal, which module services use to change its data.
    private val byId = ConcurrentHashMap<UUID, LiveAnimal>()

    private val queue = TickQueue<UUID>(nanos::nanos)

    // Region events publish membership changes. Only the tick thread mutates the ordered queue.
    private val changes = ConcurrentLinkedQueue<UUID>()

    private val reader = AnimalReader(species, codec, log)

    /** How many animals the last [think] served. */
    @Volatile
    public var lastServed: Int = 0
        private set

    init {
        behaviors?.speciesOf = { entity -> find(entity)?.let { species.get(it.data.species) } }
        behaviors?.current = { brain -> get(brain.body) ?: brain.animal }
    }

    public override fun get(entity: Entity): Individual? {
        if (scheduler.independentRegions && !scheduler.owns(entity)) return null
        // An entity that is not in the world is read, but not kept.
        val animal = find(entity) ?: if (entity.isValid) track(entity) else null
        val data = animal?.at(clock.tick) ?: reader.read(entity)
        return data?.let { reader.spec(it)?.let { spec -> data.view(spec) } }
    }

    override fun loaded(id: UUID): Individual? {
        val animal = owned(id)?.takeIf { it.since != null } ?: return null
        val data = animal.at(clock.tick)
        return reader.spec(data)?.let { data.view(it) }
    }

    private fun Individual.view(spec: CompiledSpecies): Individual = within(spec).activeData(enabled)

    /** How many animals are kept in memory; a test uses it to see that a cancelled spawn is not kept. */
    internal fun tracked(): Int = live.size

    /** Starts keeping the animal of [entity], if it is one. Call it on the thread of the entity. */
    public fun bind(entity: Entity) {
        if (find(entity) == null) track(entity)
    }

    /** Saves the animal of [entity] now. Call it on the thread of the entity. */
    public fun save(entity: Entity) {
        find(entity)?.let { checkpoint(it) }
    }

    // Settle skipped loaded ticks before a transfer or unload. Only time after this save is unloaded age.
    @Suppress("TooGenericExceptionCaught")
    private fun checkpoint(animal: LiveAnimal) {
        if (animal.since == null || animal.finished) return
        val now = clock.tick
        val elapsed = now - animal.simulatedAt
        if (elapsed > 0) {
            animal.simulatedAt = now
            try {
                advance(animal, Lod.SLEEPING, elapsed, 0.0)
            } catch (failure: RuntimeException) {
                log("MAnimals: final turn failed for ${animal.data.id}: $failure")
            }
        }
        animal.save(codec, now)
    }

    /** Read a frozen or as yet unbound body without running catch-up during a cancellable event. */
    internal fun deathData(entity: Entity): Individual? {
        if (scheduler.independentRegions && !scheduler.owns(entity)) return null
        val animal = find(entity)
        val data = if (animal == null) reader.read(entity) else animal.takeUnless { it.finished }?.at(clock.tick)
        return data?.activeData(enabled)
    }

    /** Tells the modules that the animal of [entity] died, so that they drop what they keep for it. */
    public fun forget(entity: Entity) {
        val animal = find(entity) ?: return
        finishDeath(entity, animal.data.id) {}
    }

    internal fun finishDeath(
        entity: Entity,
        id: UUID,
        publish: () -> Unit,
    ) {
        val animal = find(entity) ?: bindForDeath(entity, id) ?: return
        if (animal.finished || animal.data.id != id || byId[id] !== animal) return
        // Claim before calling listeners: they may trigger another death, and still need access to module data.
        animal.finished = true
        try {
            publish()
        } finally {
            animal.brain?.let { closing(id, "detach behavior") { behaviors?.detach(it) } }
            val data = animal.at(clock.tick)
            modules().forEach { module -> closing(id, "notify ${module.id} of death") { module.onForget(data) } }
            // A corpse can remain in the world after the event. Never rebind its old bags or owner.
            entity.clearIndividual()
            live.remove(entity.uniqueId, animal)
            byId.remove(id, animal)
            changes.add(entity.uniqueId)
            onDeath(entity)
        }
    }

    private fun bindForDeath(
        entity: Entity,
        id: UUID,
    ): LiveAnimal? {
        val data = reader.read(entity)?.takeIf { it.id == id } ?: return null
        val animal = LiveAnimal(entity, data, clock.tick, serverTick)
        return when {
            byId.putIfAbsent(id, animal) != null -> {
                null
            }

            live.putIfAbsent(entity.uniqueId, animal) == null -> {
                animal
            }

            else -> {
                byId.remove(id, animal)
                null
            }
        }
    }

    /** Saves the animal of [entity] and forgets it. Call it on the thread of the entity. */
    public fun release(entity: Entity) {
        val animal = find(entity) ?: return
        checkpoint(animal)
        if (animal.finished) return
        animal.finished = true
        animal.brain?.let { behaviors?.detach(it) }
        live.remove(entity.uniqueId, animal)
        if (byId.remove(animal.data.id, animal)) ownership()?.detached(animal.data.id, OwnerStatus.UNLOADED)
        changes.add(entity.uniqueId)
    }

    /** Folia grants the shutdown thread ownership after region ticks halt. A live plugin disable may not. */
    public fun releaseAll() {
        live.forEach { (id, animal) ->
            if (scheduler.owns(animal.body)) {
                closing(id, "save") { checkpoint(animal) }
                closing(id, "detach behavior") { animal.brain?.let { behaviors?.detach(it) } }
                closing(id, "strip model") { appearance.strip(animal.body) }
            } else {
                log("MAnimals: no shutdown ownership for $id; retaining its last persisted checkpoint")
            }
        }
        live.clear()
        byId.clear()
        changes.clear()
        queue.clear()
    }

    // One failing hook must not interrupt the remaining cleanup.
    @Suppress("TooGenericExceptionCaught")
    private inline fun closing(
        id: UUID,
        action: String,
        task: () -> Unit,
    ) {
        try {
            task()
        } catch (failure: RuntimeException) {
            log("MAnimals: could not $action for $id: $failure")
        }
    }

    /** How many animals are kept at each level of detail; `/ma debug lod` shows them. */
    public fun lodCounts(): Map<Lod, Int> = live.values.groupingBy { it.lod }.eachCount()

    /** How long the last [think] took, in milliseconds. */
    public fun lastMillis(): Double = queue.lastNanos / NANOS_PER_MILLI

    /** Applies the new content to the loaded animals: species that left freeze them, returned ones wake them. */
    public fun refresh() {
        live.values.forEach { animal ->
            onBody(animal) {
                val frozen = animal.since == null
                apply(animal)
                if (frozen && animal.since != null) ownership()?.bound(animal.data)
            }
        }
    }

    @Volatile
    private var serverTick = 0L

    /** Changes the animation of every drawn animal whose movement or state asks for another one. */
    public fun animate() {
        if (!enabled("animation")) return
        if (scheduler.independentRegions) return
        live.values.forEach { animal ->
            if (animal.animator != null || animal.profile != null) onBody(animal) { animate(animal) }
        }
    }

    private fun animate(animal: LiveAnimal) {
        animal.profile?.tick(clock.tick) ?: animal.animator?.tick(clock.tick)
    }

    private fun scheduleAnimation(animal: LiveAnimal) {
        if (animal.animationPending || (animal.animator == null && animal.profile == null)) return
        animal.animationPending = true
        scheduler.runOnEntityLater(animal.body, ANIMATION_PERIOD) {
            if (animal.finished || live[animal.body.uniqueId] !== animal) return@runOnEntityLater
            try {
                animate(animal)
            } finally {
                animal.animationPending = false
                scheduleAnimation(animal)
            }
        }
    }

    /**
     * Gives the due animals of server tick [now] their turn, within the budget (R-SIM-04); call it once a server
     * tick. Each turn runs on the thread of its animal and looks at the players near it first.
     */
    public fun think(now: Long) {
        serverTick = now
        syncMembership()
        val period = flushPeriod()
        var remaining = SAVES_PER_TICK
        val settings = simulation()
        val every: (UUID) -> Long = { id ->
            val animal = live[id]
            if (animal == null || animal.pending) Long.MAX_VALUE else settings.lod.every(animal.lod)
        }
        lastServed =
            queue.tick(now, settings.budget, every) { id ->
                val animal = live[id] ?: return@tick
                val flush = remaining > 0 && now - animal.flushedAt >= period
                if (flush) {
                    remaining--
                    animal.flushedAt = now
                }
                animal.pending = true
                onBody(animal) {
                    try {
                        turn(animal, now, settings, flush)
                    } finally {
                        animal.pending = false
                    }
                }
            }
    }

    private fun syncMembership() {
        while (true) {
            val id = changes.poll() ?: break
            queue.remove(id)
            if (live.containsKey(id)) queue.add(id)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun turn(
        animal: LiveAnimal,
        now: Long,
        settings: SimulationSettings,
        flush: Boolean,
    ) {
        // Defer simulation until the storage write completes. The next turn covers the elapsed time.
        if (animal.since == null || storing(animal.data.id)) return
        // The scheduler runs this task later than think, so the queue learns the cost from here.
        val started = nanos.nanos()
        try {
            work(animal, now, settings)
            if (flush) animal.save(codec, animal.simulatedAt)
            animal.turnFailed = false
        } catch (failure: RuntimeException) {
            if (!animal.turnFailed) log("MAnimals: turn failed for ${animal.data.id}: $failure")
            animal.turnFailed = true
        } finally {
            queue.record(nanos.nanos() - started)
        }
    }

    private fun work(
        animal: LiveAnimal,
        now: Long,
        settings: SimulationSettings,
    ) {
        val looked = animal.lookedAt
        // An animal at full detail decides every tick, but looks for players only once in `full_check` ticks.
        val lod =
            if (animal.lod == Lod.FULL && looked != null && now - looked < settings.lod.fullCheck) {
                Lod.FULL
            } else {
                levelOf(animal.body, settings.lod).also { animal.lookedAt = now }
            }
        animal.brain?.let { behaviors?.awake(it, lod != Lod.SLEEPING) }
        animal.lod = lod
        if (skipsTurn(animal, lod, now, settings)) return
        val (elapsed, speed) = progress(animal, now)
        animal.worked = now
        advance(animal, lod, elapsed, speed)
    }

    private fun advance(
        animal: LiveAnimal,
        lod: Lod,
        elapsed: Long,
        speed: Double,
    ) {
        val spec = reader.spec(animal.data) ?: return
        val stage = grow(animal, spec, elapsed)
        val data = animal.at(clock.tick).view(spec)
        animal.brain?.animal = data
        val turn = SimulationTurn(data, lod, elapsed, speed = speed, season = seasonOf(animal.body))
        if (simulate(animal, turn)) finishTurn(animal, lod, stage, data)
    }

    private fun finishTurn(
        animal: LiveAnimal,
        lod: Lod,
        stage: String?,
        data: Individual,
    ) {
        if (stage == null) {
            animal.growth?.let {
                val age = it.age(data.stage, data.stageTicks)
                animal.animator?.scale(it.scale(age) * sizeScale(data.genes))
            }
        } else {
            apply(animal)
            emit(data, stageChange(stage, data.stage))
        }
        val brain = animal.brain
        if (lod != Lod.SLEEPING && brain != null) {
            behaviors?.tick(brain, lod == Lod.FULL)
        }
    }

    /**
     * R-LIFE-01: ages [animal] by [elapsed] game ticks, feeding included (R-LIFE-03). The stage it left, or null when
     * it stayed where it was.
     */
    private fun grow(
        animal: LiveAnimal,
        spec: CompiledSpecies,
        elapsed: Long,
    ): String? {
        val growth = animal.growth ?: spec.growth()?.also { animal.growth = it }
        if (growth == null || !enabled("growth")) return null
        val age = growth.age(animal.data.stage, animal.data.stageTicks)
        val grown = growth.advance(age, elapsed)
        animal.data = animal.at(clock.tick).copy(stage = grown.age.stage, stageTicks = grown.age.ticks)
        animal.since = clock.tick
        return age.stage.takeIf { grown.changed }
    }

    // R-SIM-03: a sleeping animal gets its needs and mood once in a while, and no decisions.
    private fun skipsTurn(
        animal: LiveAnimal,
        lod: Lod,
        now: Long,
        settings: SimulationSettings,
    ): Boolean {
        val worked = animal.worked
        return lod == Lod.SLEEPING && worked != null && now - worked < settings.lod.sleepingEvery
    }

    /**
     * How many ticks the turn of [animal] stands for and how fast it moved. The turns of a simplified or sleeping
     * animal are apart, so the needs of that turn cover the whole gap (R-NEED-01). The first turn has no speed.
     */
    private fun progress(
        animal: LiveAnimal,
        now: Long,
    ): Pair<Long, Double> {
        val elapsed = animal.worked?.let { earlier -> (now - earlier).coerceAtLeast(1) } ?: 1
        val where = animal.body.location
        val speed = animal.lastX?.let { x -> hypot(where.x - x, where.z - animal.lastZ) / elapsed } ?: 0.0
        animal.lastX = where.x
        animal.lastZ = where.z
        val gameTicks = clock.tick - animal.simulatedAt
        animal.simulatedAt = clock.tick
        return gameTicks to speed
    }

    private fun levelOf(
        body: Entity,
        lod: LodSettings,
    ): Lod {
        // The players near the body: looked up on the thread of the body, where the body may be read.
        val here = body.location
        val near = nearbyPlayers(here, lod.simpleRadius)
        val distance = near.minOfOrNull { if (it.local()) it.location.distance(here) else Double.POSITIVE_INFINITY }
        return lod.level(distance ?: Double.POSITIVE_INFINITY)
    }

    private fun simulate(
        animal: LiveAnimal,
        turn: SimulationTurn,
    ): Boolean {
        if (enabled("simulation")) {
            for (module in modules()) {
                module.onSimulate(turn)
                if (animal.finished) return false
            }
            onTurn(animal.body, turn.elapsed)
        }
        return !animal.finished
    }

    private fun stageChange(
        from: String,
        stage: String?,
    ) = BehaviorEvent(STAGE_CHANGE, mapOf("from" to from, "stage" to stage.orEmpty()))

    internal fun emit(
        animal: Animal,
        event: BehaviorEvent,
    ) {
        val live = owned(animal.id) ?: return
        live.loading?.add(event) ?: behaviors?.raise(live.body, event)
    }

    // The catch-up after a load: one step for the game time the animal was not loaded (R-SIM-05).
    private fun catchUp(animal: LiveAnimal): List<BehaviorEvent> {
        val elapsed = animal.data.seenAt?.let { minOf(clock.tick - it, simulation().catchUpMax) } ?: 0L
        val spec = reader.spec(animal.data)
        if (elapsed <= 0 || spec == null) return emptyList()
        val stage = grow(animal, spec, elapsed)
        val turn =
            SimulationTurn(
                animal.at(clock.tick).view(spec),
                Lod.SLEEPING,
                elapsed,
                catchUp = true,
                season = seasonOf(animal.body),
            )
        val events = mutableListOf<BehaviorEvent>()
        animal.loading = events
        try {
            if (simulate(animal, turn) && stage != null) events += stageChange(stage, animal.data.stage)
        } finally {
            animal.loading = null
        }
        return events
    }

    /** What the body of [animal] of [spec] looks like now (Q-250): its breed, its stage and how far it grew. */
    private fun look(
        animal: LiveAnimal,
        spec: CompiledSpecies,
    ): Look {
        val growth = animal.growth ?: spec.growth()?.also { animal.growth = it }
        val age = growth?.age(animal.data.stage, animal.data.stageTicks)
        val scale = if (growth == null || age == null) 1.0 else growth.scale(age)
        return spec
            .look(
                animal.data.breed?.let(spec.breeds::get),
                age,
                scale,
                animal.data.skin?.let(spec.skins::get),
                animal.data.variant,
            ).let {
                // R-GEN-05: the `size` gene scales the model of the stage, it does not replace it.
                it.copy(scale = it.scale * sizeScale(animal.data.view(spec).genes))
            }
    }

    internal fun onAnimal(
        id: UUID,
        task: () -> Unit,
    ) {
        byId[id]?.let { onBody(it, task) }
    }

    private fun onBody(
        animal: LiveAnimal,
        task: () -> Unit,
    ) {
        // The animal may be released before the task runs.
        scheduler.runOnEntity(animal.body) { if (!animal.finished && find(animal.body) === animal) task() }
    }

    private fun find(entity: Entity): LiveAnimal? = live[entity.uniqueId]?.takeIf { it.body === entity }

    // A module may retain an immutable Animal after its body moves to another region.
    private fun owned(id: UUID): LiveAnimal? =
        byId[id]?.takeIf { !scheduler.independentRegions || scheduler.owns(it.body) }

    private fun ownership(): OwnershipLifecycle? = modules().firstNotNullOfOrNull { it as? OwnershipLifecycle }

    private fun track(entity: Entity): LiveAnimal? {
        val data = reader.read(entity) ?: return null
        val animal = LiveAnimal(entity, data, clock.tick, serverTick)
        live[entity.uniqueId] = animal
        byId[data.id] = animal
        changes.add(entity.uniqueId)
        val events = catchUp(animal)
        return animal.takeUnless { it.finished }?.also {
            apply(it)
            if (it.since != null) ownership()?.bound(it.data)
            it.brain?.inbox?.addAll(events)
        }
    }

    /**
     * Changes the saved data of the loaded [animal] with [change]; a module service calls it, on the thread of the
     * animal. An animal that is not loaded any more is left alone.
     */
    internal fun update(
        animal: Animal,
        change: (Individual) -> Individual,
    ) {
        val live = owned(animal.id) ?: return
        val changed = change(live.data)
        if (changed != live.data) {
            live.data = changed
            live.brain?.let { brain -> get(live.body)?.let { brain.animal = it } }
        }
    }

    /** R-SKIN-01: changes the skin of the loaded [animal] and draws it again; call it on the thread of the animal. */
    internal fun setSkin(
        animal: Animal,
        skin: String?,
    ): Boolean {
        val live = owned(animal.id)
        val spec = live?.let { reader.spec(it.data) }
        val allowed = skin == null || spec?.skins?.get(skin)?.allows(live.data.breed) == true
        if (live == null || spec == null || !allowed) {
            return false
        }
        update(animal) { it.copy(skin = skin) }
        apply(live)
        return true
    }

    /** The model of the loaded [animal], or null when it is not loaded now. */
    internal fun modelOf(animal: Animal): NamespacedId? = owned(animal.id)?.animator?.model

    internal fun trackerOf(animal: Animal): ModelTracker? = owned(animal.id)?.animator?.tracker

    internal fun animatorOf(animal: Animal): Animator? = owned(animal.id)?.animator

    /** The body of the loaded [animal], or null when it is not loaded now. */
    internal fun bodyOf(animal: Animal): Mob? = owned(animal.id)?.body as? Mob

    internal fun individualOf(animal: Animal): Individual? = owned(animal.id)?.data

    /** The needs of the loaded [animal] as they are now; the copy a module holds may be a turn old. */
    internal fun needsOf(animal: Animal): Map<NamespacedId, Double> =
        if (enabled("needs")) owned(animal.id)?.data?.needs ?: animal.needs else emptyMap()

    /** The weight of the loaded [animal] as it is now. */
    internal fun weightOf(animal: Animal): Double = owned(animal.id)?.data?.weight ?: animal.weight

    /**
     * R-LIFE-03: a delicacy eaten by an animal that has not grown up adds the bonus of its species to its age, never
     * more than a day of the species allows. Call it on the thread of the animal.
     */
    internal fun growOnFeed(
        animal: Animal,
        favorite: Boolean,
    ) {
        val live = owned(animal.id)?.takeIf { it.since != null }
        val spec = live?.let { reader.spec(it.data) }
        // Food that is not a delicacy, or a species that gives no bonus, leaves the growth alone.
        val perMouthful = if (favorite && enabled("growth")) spec?.growth?.feedBonus else null
        if (live != null && spec != null && perMouthful != null) bonus(live, spec, perMouthful)
    }

    // The bonus of one delicacy, when the animal is young and the day of its species has something left.
    private fun bonus(
        live: LiveAnimal,
        spec: CompiledSpecies,
        perMouthful: Long,
    ) {
        val growth = live.growth ?: spec.growth()?.also { live.growth = it }
        val age = growth?.age(live.data.stage, live.data.stageTicks)
        if (growth != null && age != null) {
            val day = clock.day
            val bonus = FeedBonus(perMouthful, spec.growth.maxBonusPerDay)
            val given = bonus.grant(day, live.data.bonusDay, live.data.bonusGiven)
            if (growth.young(age) && given > 0) grant(live, growth, age, day, given)
        }
    }

    private fun grant(
        live: LiveAnimal,
        growth: Growth,
        age: StageAge,
        day: Long,
        given: Long,
    ) {
        val grown = growth.advance(age, given)
        val before = live.data.bonusGiven.takeIf { live.data.bonusDay == day } ?: 0
        live.data =
            live.at(clock.tick).copy(
                stage = grown.age.stage,
                stageTicks = grown.age.ticks,
                bonusDay = day,
                bonusGiven = before + given,
            )
        live.since = clock.tick
        if (grown.changed) {
            apply(live)
            emit(live.data, stageChange(age.stage, grown.age.stage))
        }
    }

    /** Gives the body what its species asks for now, or freezes the animal when there is no species. */
    private fun apply(animal: LiveAnimal) {
        // The next drawing starts its own animation; the one that plays must not stay under it.
        animal.animator?.stop()
        animal.animator = null
        animal.profile = null
        val spec = reader.spec(animal.data)
        if (spec == null) {
            animal.save(codec, clock.tick)
            if (animal.since != null) ownership()?.detached(animal.data.id, OwnerStatus.UNKNOWN)
            animal.since = null
            animal.brain?.let { behaviors?.detach(it) }
            animal.brain = null
            appearance.strip(animal.body)
            return
        }
        if (animal.since == null) {
            animal.since = clock.tick
            animal.simulatedAt = clock.tick
        }
        animal.growth = spec.growth()
        if (animal.data.stage == null && animal.growth != null) {
            animal.data = animal.data.copy(stage = animal.growth?.startStage?.name)
        }
        val body = animal.body
        if (body is Mob) {
            goals.remove(body, spec.removedGoals)
            val shape = spec.body
            if (shape is BodySpec.Carrier && body.isCarrier) dressCarrier(body, shape)
        }
        val look = look(animal, spec)
        animal.animator = appearance.draw(body, spec, look, animal.data.seed, clock.tick)
        animal.brain =
            behaviors?.attach(body, animal.at(clock.tick).view(spec), spec, animal.born) { changed ->
                // Not `at(tick)`: the loaded time since the last save is not added to the data here.
                animal.data = animal.data.fromBrain(changed, enabled)
            }
        animal.brain?.animator = animal.animator.takeIf { enabled("animation") }
        animal.profile =
            appearance.profile(body, spec, look, animal.animator, animal.data.seed, clock.tick) { event ->
                animal.brain?.emit(
                    dev.roxandi.manimals.engine.behavior
                        .BehaviorEvent("marker", mapOf("name" to event)),
                )
            }
        animal.brain?.profile = animal.profile
        if (scheduler.independentRegions && enabled("animation")) scheduleAnimation(animal)
        animal.born = false
        val grown = animal.data.withNewGenes(spec).withPersonality(spec, mood().personalitySpread, axes())
        if (grown != animal.data) {
            animal.data = grown
            animal.brain?.animal = animal.at(clock.tick).view(spec)
            // Saved at once: later bounds must not change what was rolled.
            animal.save(codec, animal.simulatedAt)
        }
    }
}
