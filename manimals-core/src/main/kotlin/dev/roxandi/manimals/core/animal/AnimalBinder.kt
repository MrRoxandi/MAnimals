package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.core.behavior.Behaviors
import dev.roxandi.manimals.core.behavior.Brain
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.engine.emotion.MoodSettings
import dev.roxandi.manimals.engine.time.GameClock
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** One loaded entity with an individual. */
private class LiveAnimal(
    val body: Entity,
    /** As saved: numbers are not limited to the bounds of the species. */
    var data: Individual,
    var savedAt: Long,
) {
    /** The tick from which the loaded time is not yet in [data]; null while the animal is frozen. */
    var since: Long? = null

    /** What plays the animations of the drawn model; null while there is none. */
    @Volatile
    var animator: Animator? = null

    /** What runs the behavior of the animal; null when it has none. */
    @Volatile
    var brain: Brain? = null

    /** The animal was never saved: it is new in the world. */
    var born = data.seenAt == null

    fun at(tick: Long): Individual = since?.let { data.copy(loadedTicks = data.loadedTicks + tick - it) } ?: data

    /** Writes the animal on its body; a frozen one has nothing new and is left alone. */
    fun save(
        codec: IndividualCodec,
        tick: Long,
    ) {
        if (since == null) return
        data = at(tick).copy(seenAt = tick, behavior = brain?.snapshot() ?: data.behavior)
        since = tick
        savedAt = tick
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
 * [flushDue] saves those not saved for [flushPeriod] ticks. An entity without the saved data is not an animal. An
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
    log: (String) -> Unit,
    private val appearance: Appearance = Appearance({ null }, log = log),
    private val mood: () -> MoodSettings = { MoodSettings() },
    private val behaviors: Behaviors? = null,
) : Animals {
    private val live = ConcurrentHashMap<UUID, LiveAnimal>()

    private val reader = AnimalReader(species, codec, log)

    init {
        behaviors?.speciesOf = { entity -> find(entity)?.let { species.get(it.data.species) } }
    }

    public override fun get(entity: Entity): Individual? {
        // An entity that is not in the world is read, but not kept.
        val animal = find(entity) ?: if (entity.isValid) track(entity) else null
        val data = animal?.at(clock.tick) ?: reader.read(entity) ?: return null
        return reader.spec(data)?.let(data::within)
    }

    /** How many animals are kept in memory; a test uses it to see that a cancelled spawn is not kept. */
    internal fun tracked(): Int = live.size

    /** Starts keeping the animal of [entity], if it is one. Call it on the thread of the entity. */
    public fun bind(entity: Entity) {
        if (find(entity) == null) track(entity)
    }

    /** Saves the animal of [entity] now. Call it on the thread of the entity. */
    public fun save(entity: Entity) {
        find(entity)?.save(codec, clock.tick)
    }

    /** Saves the animal of [entity] and forgets it. Call it on the thread of the entity. */
    public fun release(entity: Entity) {
        val animal = find(entity) ?: return
        animal.save(codec, clock.tick)
        animal.brain?.let { behaviors?.detach(it) }
        live.remove(entity.uniqueId)
    }

    /**
     * Saves and forgets every animal and takes the models off; for a stopping server, where nothing can be scheduled
     * any more.
     */
    public fun releaseAll() {
        live.values.forEach {
            it.save(codec, clock.tick)
            it.brain?.let { brain -> behaviors?.detach(brain) }
            appearance.strip(it.body)
        }
        live.clear()
    }

    /** Applies the new content to the loaded animals: species that left freeze them, returned ones wake them. */
    public fun refresh() {
        live.values.forEach { animal -> onBody(animal) { apply(animal) } }
    }

    /** Saves the animals that were not saved for [flushPeriod] ticks. */
    public fun flushDue() {
        val now = clock.tick
        val period = flushPeriod()
        // ponytail: looks at every animal each tick; the tick queue of the simulation can take this over.
        live.values.filter { it.since != null && now - it.savedAt >= period }.forEach { animal ->
            animal.savedAt = now
            onBody(animal) { animal.save(codec, clock.tick) }
        }
    }

    /** Changes the animation of every drawn animal whose movement or state asks for another one. */
    public fun animate() {
        // ponytail: one task for every drawn animal each period; the levels of detail can thin this out.
        live.values.filter { it.animator != null }.forEach { animal ->
            onBody(animal) { animal.animator?.tick(clock.tick) }
        }
    }

    /** Gives every animal with a behavior its server tick; call it once a tick. */
    public fun think() {
        val behaviors = behaviors ?: return
        live.values.forEach { animal ->
            val brain = animal.brain ?: return@forEach
            if (behaviors.busy(brain)) onBody(animal) { behaviors.tick(brain) }
        }
    }

    private fun onBody(
        animal: LiveAnimal,
        task: () -> Unit,
    ) {
        // The animal may be released before the task runs.
        scheduler.runOnEntity(animal.body) { if (live[animal.body.uniqueId] === animal) task() }
    }

    private fun find(entity: Entity): LiveAnimal? = live[entity.uniqueId]?.takeIf { it.body == entity }

    private fun track(entity: Entity): LiveAnimal? {
        val data = reader.read(entity) ?: return null
        val animal = LiveAnimal(entity, data, clock.tick)
        live[entity.uniqueId] = animal
        apply(animal)
        return animal
    }

    /** Gives the body what its species asks for now, or freezes the animal when there is no species. */
    private fun apply(animal: LiveAnimal) {
        // The next drawing starts its own animation; the one that plays must not stay under it.
        animal.animator?.stop()
        animal.animator = null
        val spec = reader.spec(animal.data)
        if (spec == null) {
            animal.save(codec, clock.tick)
            animal.since = null
            animal.brain?.let { behaviors?.detach(it) }
            animal.brain = null
            appearance.strip(animal.body)
            return
        }
        if (animal.since == null) animal.since = clock.tick
        val body = animal.body
        if (body is Mob) {
            goals.remove(body, spec.removedGoals)
            val shape = spec.body
            if (shape is BodySpec.Carrier && body.isCarrier) dressCarrier(body, shape)
        }
        animal.animator = appearance.draw(body, spec, animal.data.seed, clock.tick)
        animal.brain =
            behaviors?.attach(body, animal.data, spec, animal.born) { changed ->
                // Not `at(tick)`: the loaded time since the last save is not added to the data here.
                animal.data =
                    animal.data.copy(
                        personality = changed.personality,
                        emotions = changed.emotions,
                        emotionsAt = changed.emotionsAt,
                    )
            }
        animal.brain?.animator = animal.animator
        animal.born = false
        val grown = animal.data.withNewGenes(spec).withPersonality(spec, mood().personalitySpread)
        if (grown != animal.data) {
            animal.data = grown
            animal.brain?.animal = grown
            // Saved at once: later bounds must not change what was rolled.
            animal.save(codec, clock.tick)
        }
    }
}
