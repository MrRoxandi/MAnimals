package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalDematerialized
import dev.roxandi.manimals.api.AnimalLifecycle
import dev.roxandi.manimals.api.AnimalMaterialized
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.AnimalProfileChanged
import dev.roxandi.manimals.api.AnimalProfiles
import dev.roxandi.manimals.api.AnimalRetired
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.DamagePolicy
import dev.roxandi.manimals.api.DematerializationCause
import dev.roxandi.manimals.api.ForagePolicy
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.LodPolicy
import dev.roxandi.manimals.api.MaterializationCause
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.OwnershipLifecycle
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RegionRestriction
import dev.roxandi.manimals.api.RetirementCause
import dev.roxandi.manimals.api.RetirementResult
import dev.roxandi.manimals.api.Riding
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Skins
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.core.behavior.BehaviorSettings
import dev.roxandi.manimals.core.behavior.Behaviors
import dev.roxandi.manimals.core.behavior.Brain
import dev.roxandi.manimals.core.behavior.local
import dev.roxandi.manimals.core.content.persistentCapabilities
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.scheduler.nearbyPlayers
import dev.roxandi.manimals.core.simulation.LodSettings
import dev.roxandi.manimals.core.simulation.SimulationSettings
import dev.roxandi.manimals.core.simulation.TickQueue
import dev.roxandi.manimals.core.time.NanoClock
import dev.roxandi.manimals.core.time.Phase
import dev.roxandi.manimals.core.time.RuntimeTimings
import dev.roxandi.manimals.core.time.SystemNanoClock
import dev.roxandi.manimals.core.time.measure
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.emotion.MoodSettings
import dev.roxandi.manimals.engine.emotion.Personality
import dev.roxandi.manimals.engine.life.FeedBonus
import dev.roxandi.manimals.engine.life.Growth
import dev.roxandi.manimals.engine.life.StageAge
import dev.roxandi.manimals.engine.time.GameClock
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Tameable
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.hypot

private const val NANOS_PER_MILLI = 1_000_000.0

// The behavior event of R-LIFE-01 when an animal moves to its next stage.
private const val STAGE_CHANGE = "stage_change"
private const val SAVES_PER_TICK = 8
private const val MAX_VIEWER_ATTEMPTS = 3
internal const val ANIMATION_PERIOD = 2L

private class ViewerRetry(
    val version: Any,
    val failures: Int,
)

/** One loaded entity with an individual. */
private class LiveAnimal(
    val body: Entity,
    /** As saved: numbers are not limited to the bounds of the species. */
    var data: Individual,
    var simulatedAt: Long,
    var flushedAt: Long,
    var protectedUntil: Long = Long.MIN_VALUE,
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
    @Volatile
    var finished = false

    @Volatile
    var materialized = false
    var transitions: ArrayDeque<() -> Unit>? = null
    var death = false
    var saving: NamespacedId? = null
    var profileTarget: String? = null
    val retirement = AtomicReference<CompletableFuture<RetirementResult>?>()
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

    fun canChange(next: AnimalProfile): Boolean {
        val ready = !finished && loading == null && saving == null && since != null
        if (!ready || !body.isValid || body.isDead) return false
        // A persistent body with dormant state must never become eligible for automatic retirement.
        val retiring = next.lifecycle == AnimalLifecycle.EPHEMERAL && data.profile.lifecycle != next.lifecycle
        return !retiring && body.passengers.isEmpty() && !body.isInsideVehicle
    }

    fun levelOf(
        settings: LodSettings,
        owner: UUID?,
        now: Long,
    ): Lod {
        // Full-detail animals decide every tick but only scan on full_check ticks.
        val looked = lookedAt
        if (lod == Lod.FULL && looked != null && now - looked < settings.fullCheck) return Lod.FULL
        lookedAt = now
        val here = body.location
        val near = nearbyPlayers(here, settings.simpleRadius)
        val distance =
            near.minOfOrNull {
                when {
                    !it.local() -> Double.POSITIVE_INFINITY
                    it.uniqueId == owner -> 0.0
                    else -> it.location.distance(here)
                }
            }
        val level = settings.level(distance ?: Double.POSITIVE_INFINITY)
        return if (level == Lod.FULL && data.profile.lod == LodPolicy.CROWD) Lod.SIMPLE else level
    }

    // The turns of a simplified or sleeping animal cover the whole gap. The first turn has no speed.
    fun progress(
        now: Long,
        tick: Long,
    ): Pair<Long, Double> {
        val elapsed = worked?.let { earlier -> (now - earlier).coerceAtLeast(1) } ?: 1
        val where = body.location
        val speed = lastX?.let { x -> hypot(where.x - x, where.z - lastZ) / elapsed } ?: 0.0
        lastX = where.x
        lastZ = where.z
        val gameTicks = tick - simulatedAt
        simulatedAt = tick
        worked = now
        return gameTicks to speed
    }

    fun detach(behaviors: Behaviors?) {
        val previous = brain
        brain = null
        lookedAt = null
        previous?.let { behaviors?.detach(it) }
    }

    fun deactivate(
        next: AnimalProfile?,
        modules: () -> List<AnimalModule>,
    ) {
        if (data.profile.allows("cosmetics") && next?.allows("cosmetics") != true) {
            (body as? Mob)?.cosmeticArmor(0.0)
        }
        if (data.profile.allows("riding") && next?.allows("riding") != true) {
            modules().firstNotNullOfOrNull { it as? Riding }?.dismount(data)
        }
    }

    private fun look(
        spec: CompiledSpecies,
        active: Individual,
    ): Look {
        val growth = growth ?: spec.growth()?.also { this.growth = it }
        val age = growth?.age(data.stage, data.stageTicks)
        val scale = if (growth == null || age == null) 1.0 else growth.scale(age)
        val look =
            spec.look(
                data.breed?.let(spec.breeds::get),
                age,
                scale,
                active.skin?.let(spec.skins::get),
                data.variant,
            )
        return look.copy(scale = look.scale * sizeScale(active.genes))
    }

    var modelVersion: Any? = null
    var visibleByPolicy = false
    var viewerVersion: Any? = null
    var viewerRetry: ViewerRetry? = null

    fun draw(
        spec: CompiledSpecies,
        active: Individual,
        appearance: Appearance,
        tick: Long,
        visible: Boolean,
    ) {
        modelVersion = appearance.version
        visibleByPolicy = visible
        viewerVersion = null
        viewerRetry = null
        if (!visible) {
            appearance.strip(body)
            return
        }
        val look = look(spec, active)
        val access = appearance.access
        val audience = access?.viewerVersion
        animator = appearance.draw(body, spec, look, data.seed, tick)
        if (animator != null || (look.model != null && access?.canDraw(body) == false)) viewerVersion = audience
        if (active.profile.allows("animation")) {
            profile =
                appearance.profile(body, spec, look, animator, data.seed, tick) { event ->
                    brain?.emit(BehaviorEvent("marker", mapOf("name" to event)))
                }
        }
    }

    fun grow(
        spec: CompiledSpecies,
        tick: Long,
        elapsed: Long,
    ): String? {
        val growth = growth ?: spec.growth()?.also { this.growth = it } ?: return null
        val age = growth.age(data.stage, data.stageTicks)
        val grown = growth.advance(age, elapsed)
        data = at(tick).copy(stage = grown.age.stage, stageTicks = grown.age.ticks)
        since = tick
        return age.stage.takeIf { grown.changed }
    }

    // R-LIFE-03: use the same stage clock and daily cap for every favorite mouthful.
    @Suppress("ReturnCount")
    fun bonus(
        spec: CompiledSpecies,
        clock: GameClock,
    ): String? {
        val growth = growth ?: spec.growth() ?: return null
        val day = clock.day
        val bonus = FeedBonus(spec.growth.feedBonus ?: return null, spec.growth.maxBonusPerDay)
        val given = bonus.grant(day, data.bonusDay, data.bonusGiven)
        if (given <= 0L || !growth.young(growth.age(data.stage, data.stageTicks))) return null
        val before = data.bonusGiven.takeIf { data.bonusDay == day } ?: 0
        data = data.copy(bonusDay = day, bonusGiven = before + given)
        return grow(spec, clock.tick, given)
    }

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

private fun LiveAnimal.active(policy: AnimalProfile = data.profile): Boolean =
    !finished && since != null && data.profile === policy

private fun LiveAnimal.readyForAdmission(
    entity: Entity,
    appearance: Appearance,
): Boolean {
    val drawn = body === entity && animator != null
    return drawn && modelVersion === appearance.version && viewerVersion === appearance.access?.viewerVersion
}

private fun BodyLifecycle.undoConversion(
    placed: SpawnedAnimal,
    now: Long,
): Boolean {
    val animal =
        byId[placed.animal.id]?.takeIf {
            it.body === placed.body && it.data.profile === placed.animal.profile && !it.protected(now)
        } ?: return false
    // Restore the native body before callbacks; a checkpoint would write the rejected identity again.
    (placed.body as Mob).removeWhenFarAway = checkNotNull(placed.nativeDespawn)
    placed.body.clearIndividual()
    release(animal, DematerializationCause.REMOVE)
    return true
}

private fun LiveAnimal.protected(now: Long): Boolean {
    val mob = body as? Mob ?: return true
    val persistent = data.profile.lifecycle != AnimalLifecycle.EPHEMERAL || data.sections.isNotEmpty()
    val claimed = mob.customName() != null || mob.isLeashed || (mob as? Tameable)?.isTamed == true
    val busy = !canChange(data.profile) || mob.noDamageTicks > 0 || now < protectedUntil
    return persistent || claimed || busy || mob.carriesItems()
}

private fun LiveAnimal.cancelRetirement(result: RetirementResult = RetirementResult.UNAVAILABLE) {
    retirement.getAndSet(null)?.complete(result)
}

private class Retirements(
    private val scheduler: AnimalScheduler,
    private val recorded: (UUID) -> Boolean,
    private val claim: (UUID, () -> Boolean) -> Boolean,
    private val commit: (LiveAnimal) -> RetirementResult,
) {
    fun request(
        id: UUID,
        animal: LiveAnimal,
        eligible: (Entity) -> Boolean,
    ): CompletionStage<RetirementResult> {
        val result = CompletableFuture<RetirementResult>()
        if (!animal.retirement.compareAndSet(null, result)) {
            return CompletableFuture.completedStage(RetirementResult.PROTECTED)
        }
        if (animal.finished || !animal.materialized) {
            animal.cancelRetirement()
        } else {
            runCatching {
                scheduler.runAsync { check(id, animal, result, eligible) }
            }.onFailure { animal.cancelRetirement() }
        }
        return result.minimalCompletionStage()
    }

    private fun check(
        id: UUID,
        animal: LiveAnimal,
        result: CompletableFuture<RetirementResult>,
        eligible: (Entity) -> Boolean,
    ) {
        runCatching {
            if (recorded(id)) {
                if (animal.retirement.compareAndSet(result, null)) result.complete(RetirementResult.PROTECTED)
            } else {
                scheduler.runOnEntity(animal.body) {
                    val allowed = runCatching { eligible(animal.body) }.getOrDefault(false)
                    if (allowed && claim(id) { animal.retirement.compareAndSet(result, null) }) {
                        runCatching { commit(animal) }.fold(result::complete, result::completeExceptionally)
                    } else if (animal.retirement.compareAndSet(result, null)) {
                        result.complete(RetirementResult.PROTECTED)
                    }
                }
            }
        }.onFailure {
            if (animal.retirement.compareAndSet(result, null)) result.complete(RetirementResult.UNAVAILABLE)
        }
    }
}

private typealias LoadedModules = () -> List<AnimalModule>

// A hook can end the binding. Finish its callback before cleanup and keep nested observations in order.
private fun LiveAnimal.inOrder(action: () -> Unit) {
    transitions?.let { return it.addLast(action) }
    val pending = ArrayDeque<() -> Unit>()
    transitions = pending
    try {
        action()
    } finally {
        try {
            while (pending.isNotEmpty()) pending.removeFirst()()
        } finally {
            transitions = null
        }
    }
}

private class BodyLifecycle(
    val modules: LoadedModules,
    private val codec: IndividualCodec,
    private val onUnbind: (Entity) -> Unit,
    private val log: (String) -> Unit,
    val behaviors: Behaviors?,
    private val appearance: Appearance,
) {
    val live = ConcurrentHashMap<UUID, LiveAnimal>()
    val byId = ConcurrentHashMap<UUID, LiveAnimal>()
    val changes = ConcurrentLinkedQueue<UUID>()

    fun register(animal: LiveAnimal): LiveAnimal? {
        val id = animal.data.id
        if (byId.putIfAbsent(id, animal) != null) return null
        val accepted = live.putIfAbsent(animal.body.uniqueId, animal) == null
        if (!accepted) byId.remove(id, animal)
        return animal.takeIf { accepted }
    }

    fun remove(animal: LiveAnimal) {
        val key = animal.body.uniqueId
        live.remove(key, animal)
        byId.remove(animal.data.id, animal)
        changes.add(key)
        animal.cancelRetirement()
    }

    fun release(
        animal: LiveAnimal,
        cause: DematerializationCause,
    ) {
        animal.finished = true
        animal.inOrder {
            val id = animal.data.id
            closing(id, "detach behavior") { animal.detach(behaviors) }
            closing(id, "strip model") { appearance.strip(animal.body) }
            dematerialize(animal, cause)
            if (byId[id] === animal) {
                closing(id, "detach ownership") { ownership()?.detached(id, OwnerStatus.UNLOADED) }
            }
            remove(animal)
        }
    }

    fun freeze(
        animal: LiveAnimal,
        tick: Long,
    ) {
        animal.deactivate(null, modules)
        save(animal, tick)
        if (animal.since != null) ownership()?.detached(animal.data.id, OwnerStatus.UNKNOWN)
        animal.since = null
        animal.detach(behaviors)
        appearance.strip(animal.body)
        animal.inOrder { dematerialize(animal, DematerializationCause.FREEZE) }
    }

    fun death(
        animal: LiveAnimal,
        tick: Long,
        companions: CoreCompanions?,
    ) {
        val id = animal.data.id
        closing(id, "record companion death") {
            if (animal.materialized && animal.data.profile.recoveryTicks != null && companions?.managed(id) == true) {
                save(animal, tick, recovery = true)
            }
            companions?.death(animal.at(tick), animal.body)
        }
        animal.inOrder {
            closing(id, "detach behavior") { animal.detach(behaviors) }
            closing(id, "strip model") { appearance.strip(animal.body) }
            val data = animal.at(tick)
            dematerialize(animal, DematerializationCause.DEATH)
            modules().forEach { module -> closing(id, "notify ${module.id} of death") { module.onForget(data) } }
            // A corpse can remain in the world after the event. Never rebind its old bags or owner.
            animal.body.clearIndividual()
            remove(animal)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun retire(animal: LiveAnimal) {
        val data = animal.data
        val body = animal.body
        animal.finished = true
        try {
            body.remove()
        } catch (failure: RuntimeException) {
            animal.finished = false
            throw failure
        }
        body.clearIndividual()
        release(animal, DematerializationCause.RETIRE)
        animal.inOrder {
            modules().forEach { module -> closing(data.id, "retire ${module.id}") { module.onRetire(data) } }
            AnimalRetired(data.id, body.uniqueId, data.species, data.profile.id, RetirementCause.EXPLICIT).callEvent()
        }
    }

    fun materialize(
        animal: LiveAnimal,
        cause: MaterializationCause,
    ) = animal.inOrder {
        if (animal.finished || animal.materialized || animal.since == null) return@inOrder
        animal.materialized = true
        changes.add(animal.body.uniqueId)
        val data = animal.data
        AnimalMaterialized(data.id, animal.body.uniqueId, data.species, data.profile.id, cause).callEvent()
        for (module in modules()) {
            if (animal.finished || animal.since == null) break
            closing(data.id, "bind ${module.id}") { module.onMaterialize(data) }
        }
    }

    fun dematerialize(
        animal: LiveAnimal,
        cause: DematerializationCause,
    ) {
        if (!animal.materialized) return
        animal.materialized = false
        if (cause == DematerializationCause.FREEZE) changes.add(animal.body.uniqueId)
        animal.cancelRetirement()
        val data = animal.data
        modules().forEach { module ->
            closing(data.id, "unbind ${module.id}") { module.onDematerialize(data) }
        }
        closing(data.id, "drop body state") { onUnbind(animal.body) }
        AnimalDematerialized(data.id, animal.body.uniqueId, data.species, data.profile.id, cause).callEvent()
    }

    fun commitProfile(
        animal: LiveAnimal,
        committed: Individual,
    ) {
        // The source checkpoint is complete. Persist the destination before any callback can unload the body.
        codec.write(animal.body.persistentDataContainer, committed)
        animal.data = committed
    }

    fun save(
        animal: LiveAnimal,
        tick: Long,
        recovery: Boolean = false,
    ) {
        val previous = animal.saving
        if (!recovery && (!animal.active() || previous != null)) return
        try {
            for (module in modules()) {
                if (!recovery && !animal.active()) break
                if (previous != module.id) {
                    animal.saving = module.id
                    closing(animal.data.id, "checkpoint ${module.id}") { module.onCheckpoint(animal.data) }
                }
            }
        } finally {
            animal.saving = previous
        }
        if (!recovery) animal.save(codec, tick)
    }

    // One failing hook must not interrupt the remaining cleanup.
    @Suppress("TooGenericExceptionCaught")
    inline fun closing(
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
}

private fun BodyLifecycle.ownership(): OwnershipLifecycle? =
    modules().firstNotNullOfOrNull {
        it as? OwnershipLifecycle
    }

private fun BodyLifecycle.dismiss(animal: LiveAnimal) {
    val body = animal.body
    animal.finished = true
    try {
        body.remove()
    } finally {
        if (body.isValid) {
            animal.finished = false
        } else {
            body.clearIndividual()
            release(animal, DematerializationCause.REMOVE)
        }
    }
    check(!body.isValid)
}

private fun BodyLifecycle.refresh(
    animal: LiveAnimal,
    reader: AnimalReader,
    wakeups: ResidentWakeups?,
    apply: (LiveAnimal) -> Unit,
) {
    fun resume() {
        if (animal.finished || live[animal.body.uniqueId] !== animal) return
        val previous = animal.data.profile.takeIf { animal.since != null }
        apply(animal)
        val profile = animal.data.profile
        val changed = previous?.allows("ownership") != profile.allows("ownership")
        // A reload inside the destination checkpoint leaves ownership notification to the change.
        if (changed && animal.active() && animal.profileTarget != profile.id) ownership()?.bound(animal.data)
        materialize(animal, MaterializationCause.THAW)
    }

    if (animal.since == null && reader.defer(wakeups, animal.body, reader.resolve(animal.data)) { resume() }) return
    resume()
}

/** Resolve the current content on the region thread, including after callbacks. */
private class ActiveProfiles(
    private val reader: AnimalReader,
    private val species: Species,
    private val owned: (UUID) -> LiveAnimal?,
    private val storing: (UUID) -> Boolean,
    private val lifecycle: BodyLifecycle,
    private val clock: GameClock,
    private val apply: (LiveAnimal) -> Unit,
) : AnimalProfiles {
    var companions: CoreCompanions? = null
    private val restrictions = CopyOnWriteArrayList<RegionRestriction>()

    fun clear() = restrictions.clear()

    override fun restrict(restriction: RegionRestriction): AutoCloseable {
        restrictions.add(restriction)
        return AutoCloseable { restrictions.remove(restriction) }
    }

    override fun permits(
        profile: AnimalProfile,
        action: ProfileAction,
        at: Location,
    ): Boolean = restrictions.all { it.allows(profile, action, at.clone()) }

    override fun resolve(
        id: String,
        species: NamespacedId,
    ): AnimalProfile? = reader.profile(id, species)?.takeIf { this.species.get(species) != null }

    fun current(animal: Animal): AnimalProfile? {
        val live =
            owned(animal.id)?.takeUnless { it.finished || (it.since == null && it.loading == null) } ?: return null
        val data = live.data
        return data.profile.takeIf { reader.profile(it.id, data.species) === it }
    }

    override fun change(
        animal: Animal,
        id: String,
    ): Boolean = companions?.managed(animal.id) != true && change(animal, id, null)

    private fun permitted(
        next: AnimalProfile,
        live: LiveAnimal,
    ): Boolean {
        val here = live.body.location
        return permits(next, ProfileAction.CHANGE, here) && permits(next, ProfileAction.ENTER, here)
    }

    @Suppress("ReturnCount")
    fun change(
        animal: Animal,
        id: String,
        assign: ((Individual) -> Individual?)?,
    ): Boolean {
        val live = owned(animal.id) ?: return false
        if (live.profileTarget != null) return false
        val before = current(animal) ?: return false
        val next = resolve(id, live.data.species) ?: return false
        if (before !== animal.profile || !live.canChange(next)) return false
        if (before.id == id && assign == null) return false
        // Restrictions, checkpoints and stale command listeners can all call change synchronously.
        live.profileTarget = next.id
        try {
            if (!permitted(next, live)) return false
            if (!stillCurrent(animal, live, next)) return false
            if (!transition(live, next, assign)) return false
        } finally {
            live.profileTarget = null
        }
        if (before.id != id) AnimalProfileChanged(animal.id, before, live.data.profile).callEvent()
        return true
    }

    private fun stillCurrent(
        animal: Animal,
        live: LiveAnimal,
        next: AnimalProfile,
    ): Boolean = current(animal) === animal.profile && !storing(animal.id) && live.canChange(next)

    @Suppress("ReturnCount")
    private fun transition(
        live: LiveAnimal,
        next: AnimalProfile,
        assign: ((Individual) -> Individual?)?,
    ): Boolean {
        val before = live.data.profile

        fun valid(): Boolean =
            owned(live.data.id) === live &&
                current(live.data) === before &&
                resolve(next.id, live.data.species) === next

        lifecycle.save(live, clock.tick)
        if (!valid()) return false
        live.deactivate(next, lifecycle.modules)
        if (!valid()) return false
        live.detach(lifecycle.behaviors)
        if (!valid() || live.brain != null) return false
        val committed = destination(live, next, assign)
        if (committed == null || !valid()) {
            if (valid()) apply(live)
            return false
        }
        lifecycle.commitProfile(live, committed)
        if (assign != null) companions?.assigned(committed.id)
        live.simulatedAt = clock.tick
        apply(live)
        lifecycle.save(live, clock.tick)
        if (owned(live.data.id) === live && current(live.data)?.id == next.id) {
            lifecycle.ownership()?.bound(live.data)
        }
        return true
    }

    private fun destination(
        live: LiveAnimal,
        next: AnimalProfile,
        assign: ((Individual) -> Individual?)?,
    ): Individual? {
        val checkpoint = live.data
        val destination = checkpoint.copy(profile = next)
        if (assign == null) return destination
        // A restriction can synchronously write a newer bond or another module section.
        return assign(destination)?.takeIf { live.data === checkpoint }
    }
}

/** Reads individuals and their species; what cannot be used is reported once. */
private class AnimalReader(
    private val species: Species,
    private val codec: IndividualCodec,
    private val log: (String) -> Unit,
    private val profiles: () -> Map<String, AnimalProfile>,
) {
    // What was warned about already: species ids and the ids of entities with unreadable data.
    private val warned = ConcurrentHashMap.newKeySet<Any>()

    fun profile(
        id: String,
        species: NamespacedId,
    ): AnimalProfile? = profiles()[id]?.takeIf { it.species.isEmpty() || species in it.species }

    // Frozen bodies can hold only the profile ID read from disk.
    fun resolve(data: Individual): Individual {
        val policy = profile(data.profile.id, data.species) ?: return data
        return if (data.profile === policy) data else data.copy(profile = policy)
    }

    fun defer(
        wakeups: ResidentWakeups?,
        body: Entity,
        data: Individual,
        resume: (Long) -> Unit,
    ): Boolean =
        data.profile.lifecycle == AnimalLifecycle.EPHEMERAL &&
            !incompatible(data, data.profile) && wakeups?.defer(body, data.id, resume) == true

    fun binding(
        entity: Entity,
        expected: UUID?,
        companions: CoreCompanions?,
        wakeups: ResidentWakeups?,
        resume: (UUID, Long) -> Unit,
    ): Individual? {
        val raw =
            read(entity)?.takeIf { (expected == null || it.id == expected) && it.admitted(entity, companions) }
                ?: return null
        val data = resolve(raw)
        val id = data.id
        return data.takeUnless { expected == null && defer(wakeups, entity, data) { resume(id, it) } }
    }

    fun spec(data: Individual): CompiledSpecies? {
        val id = data.species
        val spec = species.get(id)
        if (spec != null) {
            warned.remove(id)
        } else if (warned.add(id)) {
            log("MAnimals: there is no species $id; its animals are frozen until it returns")
        }
        val name = data.profile.id
        val policy = profile(name, id)
        if (policy == null || incompatible(data, policy)) {
            if (warned.add(name)) log("MAnimals: profile $name unavailable for $id; affected animals are frozen")
            return null
        }
        warned.remove(name)
        return spec
    }

    // A profile may have been redefined while the body was unloaded.
    private fun incompatible(
        data: Individual,
        policy: AnimalProfile,
    ): Boolean =
        policy.lifecycle == AnimalLifecycle.EPHEMERAL &&
            data.sections.keys.any {
                it.namespace == NamespacedId.DEFAULT_NAMESPACE && it.path in persistentCapabilities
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

private class ModelUpdates(
    private val appearance: Appearance,
    private val clock: GameClock,
    private val scheduler: AnimalScheduler,
    private val enabled: () -> Boolean,
    private val policies: AnimalProfiles,
    private val redraw: (LiveAnimal, Boolean) -> Unit,
) {
    private var drawings = emptyList<LiveAnimal>().iterator()

    fun clear() {
        drawings = emptyList<LiveAnimal>().iterator()
    }

    fun tick(
        animals: Collection<LiveAnimal>,
        limit: Int,
        timings: RuntimeTimings?,
        onBody: (LiveAnimal, () -> Unit) -> Unit,
    ) {
        if (scheduler.independentRegions) return
        if (!drawings.hasNext()) drawings = animals.iterator()
        repeat(limit.coerceAtLeast(1)) {
            if (!drawings.hasNext()) return
            val animal = drawings.next()
            if (animal.active()) onBody(animal) { timings.measure(Phase.MODEL) { animate(animal, limit > 0) } }
        }
    }

    private fun animate(
        animal: LiveAnimal,
        playAnimation: Boolean = true,
    ) {
        val policy = animal.data.profile
        val visible = policies.permits(policy, ProfileAction.VISIBILITY, animal.body.location)
        if (!animal.active(policy)) return
        if (animal.modelVersion !== appearance.version || visible != animal.visibleByPolicy) {
            redraw(animal, visible)
        } else if (visible) {
            updateViewers(animal)
        }
        if (!animal.active() || animal.modelVersion !== appearance.version) return
        if (playAnimation && enabled() && animal.data.profile.allows("animation")) {
            animal.profile?.tick(clock.tick) ?: animal.animator?.tick(clock.tick)
        }
    }

    private fun updateViewers(animal: LiveAnimal) {
        val access = appearance.access ?: return
        val version = access.viewerVersion
        val failures = animal.viewerRetry?.takeIf { it.version === version }?.failures ?: 0
        if (animal.viewerVersion == null || animal.viewerVersion === version || failures >= MAX_VIEWER_ATTEMPTS) return
        val body = animal.body
        val carrier = body.isCarrier
        val tracker = animal.animator?.tracker
        if (tracker == null) {
            if (access.canDraw(body)) redraw(animal, true) else animal.viewerVersion = version
        } else if (carrier || access.allReady) {
            if (carrier && failures == 0) access.show(body, true)
            refresh(animal, tracker, access, version, failures)
        } else {
            redraw(animal, true)
        }
    }

    private fun refresh(
        animal: LiveAnimal,
        tracker: ModelTracker,
        access: ModelAccess,
        version: Any,
        failures: Int,
    ) {
        fun current() =
            animal.active() && animal.animator?.tracker === tracker &&
                animal.modelVersion === access.version && version === access.viewerVersion

        if (!current()) return
        val refreshed = appearance.refreshViewers(tracker, version)
        if (current()) {
            animal.viewerRetry = if (refreshed) null else ViewerRetry(version, failures + 1)
            if (refreshed) animal.viewerVersion = version
        }
    }

    fun schedule(animal: LiveAnimal) {
        if (!scheduler.independentRegions || animal.animationPending) return
        val unmodeled = animal.animator == null && animal.profile == null
        if (animal.visibleByPolicy && unmodeled && appearance.access == null) return
        animal.animationPending = true
        scheduler.runOnEntityLater(animal.body, ANIMATION_PERIOD) {
            try {
                if (animal.active()) animate(animal)
            } finally {
                animal.animationPending = false
                if (animal.active()) schedule(animal)
            }
        }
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
    private val species: Species,
    private val codec: IndividualCodec,
    goals: GoalController,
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
    /** Drop transient state associated with the body. */
    onUnbind: (Entity) -> Unit = {},
    /** The season of the world of an animal, one of `Seasons.ALL`; null without a `SeasonProvider` (R-BRG-02). */
    private val seasonOf: (Entity) -> String? = { null },
    private val nanos: NanoClock = SystemNanoClock(),
    private val enabled: (String) -> Boolean = { true },
    internal val storing: (UUID) -> Boolean = { false },
    profiles: () -> Map<String, AnimalProfile> = { mapOf("legacy" to AnimalProfile.LEGACY) },
    private val protectionTicks: () -> Long = { BehaviorSettings().threatMemory },
    recorded: (UUID) -> Boolean = { false },
    claimRetirement: (UUID, () -> Boolean) -> Boolean = { _, claim -> claim() },
) : Animals {
    private val lifecycle = BodyLifecycle(modules, codec, onUnbind, log, behaviors, appearance)
    private val live = lifecycle.live
    private val byId = lifecycle.byId

    private val queue = TickQueue<UUID>(nanos::nanos)

    // Region events publish membership changes. Only the tick thread mutates the ordered queue.
    private val changes = lifecycle.changes

    private val reader = AnimalReader(species, codec, log, profiles)
    internal val goals = ConversionGoals(goals)
    internal var wakeups: ResidentWakeups? = null
    private val retirements = Retirements(scheduler, recorded, claimRetirement, ::retire)
    private val active = ActiveProfiles(reader, species, ::owned, storing, lifecycle, clock, ::apply)
    internal val policies: AnimalProfiles get() = active

    internal var companionLifecycle: CoreCompanions?
        get() = active.companions
        set(value) {
            active.companions = value
        }

    internal fun binding(id: UUID): Any? = owned(id)?.takeIf { it.active() }

    internal fun assign(
        animal: Animal,
        profile: String,
        edit: (Individual) -> Individual?,
    ): Boolean = active.change(animal, profile, edit)

    internal fun dismiss(body: Mob) = lifecycle.dismiss(checkNotNull(find(body)))

    internal fun undoConversion(placed: SpawnedAnimal) = lifecycle.undoConversion(placed, serverTick)

    internal fun current(animal: Animal): AnimalProfile? = active.current(animal)

    internal fun canHarm(body: Entity): Boolean {
        if (!body.hasIndividual) return true
        val profile = get(body)?.profile
        return profile?.damage == DamagePolicy.NORMAL &&
            policies.permits(profile, ProfileAction.HARM, body.location)
    }

    /** How many animals the last [think] served. */
    @Volatile
    public var lastServed: Int = 0
        private set

    init {
        behaviors?.speciesOf = { entity -> find(entity)?.let { species.get(it.data.species) } }
        behaviors?.herdMember = { entity -> find(entity)?.let { current(it.data) }?.allows("herd") == true }
        behaviors?.current = { brain -> get(brain.body) ?: brain.animal }
    }

    public override fun get(entity: Entity): Individual? {
        if (scheduler.independentRegions && !scheduler.owns(entity)) return null
        // An entity that is not in the world is read, but not kept.
        val animal = find(entity) ?: if (entity.isValid) track(entity) else null
        val data =
            animal?.at(clock.tick) ?: reader.read(entity)?.takeUnless {
                entity.isValid &&
                    (companionLifecycle?.managed(it.id) == true || it.awaitingCollection(companionLifecycle))
            }
        return data?.let { reader.spec(it)?.let { spec -> data.view(spec) } }
    }

    internal fun diagnosticId(id: UUID): UUID? =
        owned(id)?.data?.id ?: live[id]?.takeIf { scheduler.owns(it.body) }?.data?.id

    override fun loaded(id: UUID): Individual? {
        val animal = owned(id)?.takeIf { it.since != null && !it.finished } ?: return null
        val data = animal.at(clock.tick)
        return reader.spec(data)?.let { data.view(it) }
    }

    private fun Individual.view(spec: CompiledSpecies): Individual {
        val data = reader.resolve(this)
        return data.within(spec).activeData { enabled(it) && data.profile.allows(it) }
    }

    /** How many animals are kept in memory; a test uses it to see that a cancelled spawn is not kept. */
    internal fun tracked(): Int = live.size

    /** Starts keeping the animal of [entity], if it is one. Call it on the thread of the entity. */
    public fun bind(entity: Entity) {
        if (find(entity) == null) track(entity)
    }

    internal fun protect(entity: Entity) {
        val animal = find(entity)
        if (animal == null && wakeups?.pendingId(entity) == null) return
        val until = serverTick + protectionTicks().coerceAtLeast(1)
        if (animal != null) animal.protectedUntil = until else wakeups?.protect(entity, until)
    }

    internal fun recorded(id: UUID) {
        byId[id]?.cancelRetirement(RetirementResult.PROTECTED)
    }

    override fun retire(id: UUID): CompletionStage<RetirementResult> = retireIf(id) { true }

    internal fun retireIf(
        id: UUID,
        eligible: (Entity) -> Boolean,
    ): CompletionStage<RetirementResult> =
        byId[id]?.let { retirements.request(id, it, eligible) }
            ?: CompletableFuture.completedStage(RetirementResult.UNAVAILABLE)

    internal fun activeBody(id: UUID): Entity? = owned(id)?.takeIf { it.active() }?.body

    internal val backlog: Int get() = queue.backlog
    internal val degraded: Boolean get() = queue.exhausted || lastMillis() >= simulation().budget.maxMillis

    @Suppress("ReturnCount")
    private fun retire(animal: LiveAnimal): RetirementResult {
        val data = animal.data
        if (owned(data.id) !== animal || current(data) == null || reader.spec(data) == null) {
            return RetirementResult.UNAVAILABLE
        }
        if (companionLifecycle?.managed(data.id) == true) return RetirementResult.PROTECTED
        if (!animal.materialized || storing(data.id) || animal.protected(serverTick)) return RetirementResult.PROTECTED
        lifecycle.retire(animal)
        return RetirementResult.RETIRED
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
                if (!paused(animal)) advance(animal, Lod.SLEEPING, elapsed, 0.0)
            } catch (failure: RuntimeException) {
                log("MAnimals: final turn failed for ${animal.data.id}: $failure")
            }
        }
        lifecycle.save(animal, now)
    }

    /** Read a frozen or as yet unbound body without running catch-up during a cancellable event. */
    internal fun deathData(entity: Entity): Individual? {
        if (scheduler.independentRegions && !scheduler.owns(entity)) return null
        val animal = find(entity)
        val data = if (animal == null) reader.read(entity) else animal.takeUnless { it.finished }?.at(clock.tick)
        return data?.let {
            val effective = reader.profile(it.profile.id, it.species) ?: AnimalProfile(it.profile.id)
            it.copy(profile = effective).activeData { name -> enabled(name) && effective.allows(name) }
        }
    }

    /** Tells the modules that the animal of [entity] died, so that they drop what they keep for it. */
    public fun forget(entity: Entity) {
        val id = find(entity)?.data?.id ?: wakeups?.pendingId(entity) ?: return
        finishDeath(entity, id) { wakeups?.forgotten(id, entity) }
    }

    internal fun finishDeath(
        entity: Entity,
        id: UUID,
        publish: () -> Unit,
    ) {
        val animal = find(entity) ?: bindForDeath(entity, id) ?: return
        if (animal.finished || animal.data.id != id || byId[id] !== animal) return
        wakeups?.cancel(entity)
        // Claim before calling listeners: they may trigger another death, and still need access to module data.
        animal.finished = true
        animal.death = true
        try {
            publish()
        } finally {
            lifecycle.death(animal, clock.tick, companionLifecycle)
        }
    }

    private fun bindForDeath(
        entity: Entity,
        id: UUID,
    ): LiveAnimal? {
        val data =
            reader.read(entity)?.takeIf { it.id == id && it.admitted(entity, companionLifecycle) }
                ?: return null
        return lifecycle.register(LiveAnimal(entity, data, clock.tick, serverTick))
    }

    /** Saves the animal of [entity] and forgets it. Call it on the thread of the entity. */
    public fun release(entity: Entity) = release(entity, DematerializationCause.UNLOAD)

    internal fun release(
        entity: Entity,
        cause: DematerializationCause,
    ) {
        wakeups?.cancel(entity)
        val animal = find(entity) ?: return
        checkpoint(animal)
        if (animal.finished) return
        lifecycle.release(animal, cause)
    }

    /** Folia grants the shutdown thread ownership after region ticks halt. A live plugin disable may not. */
    public fun releaseAll() {
        wakeups?.clear()
        live.forEach { (id, animal) ->
            if (scheduler.owns(animal.body)) {
                lifecycle.closing(id, "release") { release(animal.body, DematerializationCause.SHUTDOWN) }
            } else {
                log("MAnimals: no shutdown ownership for $id; retaining its last persisted checkpoint")
            }
            animal.finished = true
            animal.cancelRetirement()
        }
        live.clear()
        byId.clear()
        changes.clear()
        queue.clear()
        updates.clear()
        active.clear()
    }

    /** How many animals are kept at each level of detail; `/ma debug lod` shows them. */
    public fun lodCounts(): Map<Lod, Int> = live.values.groupingBy { it.lod }.eachCount()

    /** How long the last [think] took, in milliseconds. */
    public fun lastMillis(): Double = queue.lastNanos / NANOS_PER_MILLI

    /** Applies the new content to the loaded animals: species that left freeze them, returned ones wake them. */
    public fun refresh() {
        live.values.forEach { animal ->
            onBody(animal) { lifecycle.refresh(animal, reader, wakeups, ::apply) }
        }
    }

    @Volatile
    private var serverTick = 0L

    private val updates = ModelUpdates(appearance, clock, scheduler, { enabled("animation") }, policies, ::redraw)
    internal var timings: RuntimeTimings? = null

    /** Rotate through a bounded slice even when animation is disabled: pack changes still affect visibility. */
    public fun animate(): Unit = updates.tick(live.values, simulation().budget.maxAnimals, timings, ::onBody)

    private fun redraw(
        animal: LiveAnimal,
        visible: Boolean,
    ) {
        val spec = reader.spec(animal.data) ?: return
        val policy = animal.data.profile
        lifecycle.closing(animal.data.id, "stop animation") { animal.animator?.stop() }
        animal.animator = null
        animal.profile = null
        if (visible) appearance.strip(animal.body)
        if (animal.active(policy) && reader.spec(animal.data) === spec) {
            animal.draw(spec, animal.at(clock.tick).view(spec), appearance, clock.tick, visible)
            animal.brain?.animator = animal.animator.takeIf { enabled("animation") && policy.allows("animation") }
            animal.brain?.profile = animal.profile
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
            if (live[id]?.materialized == true) queue.add(id)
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
        if (animal.since == null || storing(animal.data.id) || companionLifecycle?.busy(animal.data.id) == true) return
        // The scheduler runs this task later than think, so the queue learns the cost from here.
        val started = nanos.nanos()
        try {
            work(animal, now, settings)
            if (flush) timings.measure(Phase.SAVE) { lifecycle.save(animal, animal.simulatedAt) }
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
        val policy = animal.data.profile
        val owner = if (policy.pauseOffline || policy.lod == LodPolicy.OWNER) ownerOf(animal) else null
        val paused = paused(animal, owner)
        val selected = animal.data.skin != null && policy.allows("skins")
        if (selected && (paused || !simulates(policy))) {
            modules().firstNotNullOfOrNull { it as? Skins }?.expireTrials(animal.data)
        }
        val lod = animal.levelOf(settings.lod, owner.takeIf { policy.lod == LodPolicy.OWNER }, now)
        animal.brain?.let { behaviors?.awake(it, !paused && lod != Lod.SLEEPING) }
        animal.lod = lod
        if (skipsTurn(animal, lod, now, settings)) return
        val (elapsed, speed) = animal.progress(now, clock.tick)
        if (!paused) advance(animal, lod, elapsed, speed)
    }

    private fun advance(
        animal: LiveAnimal,
        lod: Lod,
        elapsed: Long,
        speed: Double,
    ) {
        val spec = reader.spec(animal.data)?.takeIf { current(animal.data) != null } ?: return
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
    ): String? =
        if (enabled("growth") && animal.data.profile.allows("growth")) animal.grow(spec, clock.tick, elapsed) else null

    private fun paused(
        animal: LiveAnimal,
        owner: UUID? = if (animal.data.profile.pauseOffline) ownerOf(animal) else null,
    ): Boolean = animal.data.profile.pauseOffline && owner != null && animal.body.server.getPlayer(owner) == null

    private fun ownerOf(animal: LiveAnimal): UUID? {
        if (!animal.data.profile.allows("taming")) return null
        return modules().firstNotNullOfOrNull { it as? Taming }?.owner(animal.data)
    }

    private fun simulates(policy: AnimalProfile) = enabled("simulation") && policy.allows("simulation")

    private fun simulate(
        animal: LiveAnimal,
        turn: SimulationTurn,
    ): Boolean {
        val policy = turn.animal.profile
        if (simulates(policy)) {
            for (module in modules()) {
                if (!policy.allows(module.id.value)) continue
                module.onSimulate(turn)
                if (animal.finished || animal.data.profile !== policy) return false
            }
            if (policy.allows("stations") && policy.forage == ForagePolicy.FULL &&
                policies.permits(policy, ProfileAction.EDIT, animal.body.location)
            ) {
                onTurn(animal.body, turn.elapsed)
            }
        }
        return !animal.finished
    }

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
        if (elapsed <= 0 || spec == null || animal.data.profile.pauseOffline) return emptyList()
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

    @Suppress("ReturnCount")
    private fun track(
        entity: Entity,
        expected: UUID? = null,
        protectedUntil: Long = Long.MIN_VALUE,
    ): LiveAnimal? {
        val data =
            reader.binding(entity, expected, companionLifecycle, wakeups) { id, until -> track(entity, id, until) }
                ?: return null
        val animal = lifecycle.register(LiveAnimal(entity, data, clock.tick, serverTick, protectedUntil)) ?: return null
        wakeups?.takeProtection(entity, data.id)?.let { animal.protectedUntil = it }
        val events = catchUp(animal)
        return animal.takeUnless { it.finished }?.also {
            apply(it)
            if (it.active()) lifecycle.ownership()?.bound(it.data)
            it.brain?.inbox?.addAll(events)
            val cause = if (data.seenAt == null) MaterializationCause.SPAWN else MaterializationCause.RESTORE
            lifecycle.materialize(it, cause)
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

    internal fun restoreSection(
        animal: Animal,
        id: NamespacedId,
        before: Individual,
        reserved: Individual,
    ) {
        val live = owned(animal.id) ?: return
        if (live.finished || live.data.sections[id] !== reserved.sections[id]) return
        update(animal) { it.copy(sections = it.sections + (id to before.sections.getValue(id))) }
        // A freeze saved the reservation and suppresses further saves until the content returns.
        if (live.since == null) codec.write(live.body.persistentDataContainer, live.data)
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
    internal fun modelOf(animal: Animal): NamespacedId? = animatorOf(animal)?.model

    internal fun trackerOf(animal: Animal): ModelTracker? = animatorOf(animal)?.tracker

    /** A new carrier cannot wait for the next visibility batch after a materialization listener. */
    internal fun readyForAdmission(
        animal: Animal,
        body: Entity,
    ): Boolean = owned(animal.id)?.readyForAdmission(body, appearance) == true

    internal fun animatorOf(animal: Animal): Animator? =
        owned(animal.id)?.takeIf { it.modelVersion === appearance.version }?.animator

    /** The body of the loaded [animal], or null when it is not loaded now. */
    internal fun bodyOf(animal: Animal): Mob? = owned(animal.id)?.body as? Mob

    internal fun individualOf(animal: Animal): Individual? = owned(animal.id)?.data

    // A module may checkpoint its own section even during freeze. Confirmed death also drains dormant cargo.
    internal fun finishing(
        animal: Animal,
        section: NamespacedId,
    ): Boolean = owned(animal.id)?.let { it.death || it.saving == section } == true

    /** The needs of the loaded [animal] as they are now; the copy a module holds may be a turn old. */
    internal fun needsOf(animal: Animal): Map<NamespacedId, Double> {
        if (!enabled("needs") || current(animal)?.allows("needs") != true) return emptyMap()
        return owned(animal.id)?.data?.needs ?: animal.needs
    }

    /** The weight of the loaded [animal] as it is now. */
    internal fun weightOf(animal: Animal): Double =
        if (current(animal)?.allows("needs") == true) owned(animal.id)?.data?.weight ?: animal.weight else 1.0

    /**
     * R-LIFE-03: a delicacy eaten by an animal that has not grown up adds the bonus of its species to its age, never
     * more than a day of the species allows. Call it on the thread of the animal.
     */
    @Suppress("ReturnCount")
    internal fun growOnFeed(
        animal: Animal,
        favorite: Boolean,
    ) {
        if (!favorite || !enabled("growth") || current(animal)?.allows("growth") != true) return
        val live = owned(animal.id) ?: return
        val spec = reader.spec(live.data) ?: return
        val from = live.bonus(spec, clock) ?: return
        apply(live)
        emit(live.data, stageChange(from, live.data.stage))
    }

    /** Gives the body what its species asks for now, or freezes the animal when there is no species. */
    private fun apply(animal: LiveAnimal) {
        // The next drawing starts its own animation; the one that plays must not stay under it.
        animal.animator?.stop()
        animal.animator = null
        animal.profile = null
        val spec = reader.spec(animal.data) ?: return lifecycle.freeze(animal, clock.tick)
        if (animal.since == null) {
            animal.since = clock.tick
            animal.simulatedAt = clock.tick
        }
        val policy = checkNotNull(reader.profile(animal.data.profile.id, spec.id))
        val previous = animal.data.profile
        if (previous.capabilities != policy.capabilities || previous.forage != policy.forage) {
            animal.deactivate(policy, modules)
            lifecycle.save(animal, clock.tick)
            animal.detach(behaviors)
            animal.simulatedAt = clock.tick
        }
        if (previous !== policy) animal.data = animal.data.copy(profile = policy)
        animal.growth = spec.growth()
        if (animal.data.stage == null && animal.growth != null) {
            animal.data = animal.data.copy(stage = animal.growth?.startStage?.name)
        }
        if (!draw(animal, spec, policy)) return
        animal.born = false
        val genes = if (policy.allows("genetics")) animal.data.withNewGenes(spec) else animal.data
        val character = policy.allows("personality")
        val grown = if (character) genes.withPersonality(spec, mood().personalitySpread, axes()) else genes
        if (grown != animal.data) {
            animal.data = grown
            animal.brain?.animal = animal.at(clock.tick).view(spec)
            // Saved at once: later bounds must not change what was rolled.
            lifecycle.save(animal, animal.simulatedAt)
        }
    }

    private fun draw(
        animal: LiveAnimal,
        spec: CompiledSpecies,
        policy: AnimalProfile,
    ): Boolean {
        val body = animal.body
        if (body is Mob && policy.allows("behavior")) goals.remove(body, spec.removedGoals)
        val shape = spec.body
        if (shape is BodySpec.Carrier && body is Mob && body.isCarrier) dressCarrier(body, shape)
        val visible = policies.permits(policy, ProfileAction.VISIBILITY, body.location)
        val active = animal.at(clock.tick).view(spec)
        if (animal.active(policy)) animal.draw(spec, active, appearance, clock.tick, visible)
        val behavior = behaviors?.takeIf { animal.active(policy) && policy.allows("behavior") }
        val attached =
            behavior?.attach(body, active, spec, animal.born) { changed ->
                // Not `at(tick)`: the loaded time since the last save is not added to the data here.
                animal.data = animal.data.fromBrain(changed) { enabled(it) && animal.data.profile.allows(it) }
            }
        // Rebinding can complete a command whose listener attaches a replacement brain.
        if (!animal.active(policy) || attached !== behaviors?.brain(body)) return false
        animal.brain = attached
        attached?.policyCurrent = { reader.profile(policy.id, spec.id) === policy }
        attached?.permits = { action, at -> policies.permits(policy, action, at) }
        attached?.animator = animal.animator.takeIf { enabled("animation") && policy.allows("animation") }
        attached?.profile = animal.profile
        updates.schedule(animal)
        return true
    }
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

private fun stageChange(
    from: String,
    stage: String?,
) = BehaviorEvent(STAGE_CHANGE, mapOf("from" to from, "stage" to stage.orEmpty()))
