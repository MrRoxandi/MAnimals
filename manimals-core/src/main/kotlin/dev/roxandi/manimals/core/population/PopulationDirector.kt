package dev.roxandi.manimals.core.population

import dev.roxandi.manimals.api.AnimalLifecycle
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.PopulationAnchor
import dev.roxandi.manimals.api.PopulationMetrics
import dev.roxandi.manimals.api.PopulationReason
import dev.roxandi.manimals.api.PopulationResult
import dev.roxandi.manimals.api.PopulationView
import dev.roxandi.manimals.api.Populations
import dev.roxandi.manimals.api.RetirementResult
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.CoreSpawner
import dev.roxandi.manimals.core.animal.SpawnedAnimal
import dev.roxandi.manimals.core.animal.hasIndividual
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.time.SystemNanoClock
import dev.roxandi.manimals.engine.random.RandomSource
import org.bukkit.Location
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Mob
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

private const val MAX_RETRIES = 3
private const val NANOS_PER_MILLI = 1_000_000
private const val MAX_PROBES = 4

private fun CompiledSkin.hasModel() = stages.values.any { it.model != null }

private fun CompiledSpecies.needsModel() =
    body is BodySpec.Carrier || stages.any { it.model != null } ||
        variants.values.any(CompiledSkin::hasModel) || skins.values.any(CompiledSkin::hasModel) ||
        breeds.values.any { breed ->
            breed.stages.values.any { it.model != null } || breed.variants.values.any(CompiledSkin::hasModel)
        }

private fun PopulationAnchor.matches(at: Location) =
    world == at.world.name && x == at.blockX && y == at.blockY && z == at.blockZ

private class Area(
    val habitat: Habitat,
) {
    var reason = PopulationReason.NO_VIEWER
    var next = 0L
    var evaluated = 0L
    var group = 0
    var leader: UUID? = null
    val model = habitat.species.needsModel()

    fun pause(now: Long) {
        group = 0
        next = now + habitat.limits.delay
    }
}

private class Request(
    val conversion: CreatureSpawnEvent? = null,
) {
    val result = CompletableFuture<PopulationResult>()
}

/** Global Paper tick owns admissions, including deferred API requests and native conversions. */
@Suppress("TooManyFunctions", "LongParameterList")
internal class PopulationDirector(
    private val server: Server,
    private val services: MAnimals,
    private val scheduler: AnimalScheduler,
    private val binder: AnimalBinder,
    private val spawner: CoreSpawner,
    private val random: RandomSource,
    private val log: (String) -> Unit,
) : Populations,
    Listener {
    private val clock = SystemNanoClock()
    private val now get() = services.gameTick()
    private var areas = emptyMap<String, Area>()
    private var conversions = emptyMap<Triple<String, EntityType, CreatureSpawnEvent.SpawnReason>, Habitat>()
    private val order = ArrayDeque<Area>()
    private val requests = linkedMapOf<String, Request>()
    private var outstanding = 0
    private var admitted = 0L
    private var retired = 0L
    private var skipped = 0L
    private var nanos = 0L
    private var busy = false
    private var reservation: Area? = null
    private val cancelled = mutableMapOf<UUID, CreatureSpawnEvent>()
    private val slots = PopulationSlots(server, binder) { id -> areas[id]?.pause(now) }
    private val wakeups = slots.wakeups

    fun enable(
        plugin: Plugin,
        definitions: Map<String, Habitat>,
    ) {
        configure(definitions)
        if (scheduler.independentRegions) return
        server.worlds.forEach(slots::restore)
        binder.wakeups = wakeups
        server.pluginManager.registerEvents(slots, plugin)
        server.pluginManager.registerEvents(this, plugin)
    }

    fun disable() {
        binder.wakeups = null
        wakeups.clear()
        configure(emptyMap())
        HandlerList.unregisterAll(this)
        HandlerList.unregisterAll(slots)
    }

    fun configure(definitions: Map<String, Habitat>) {
        val cancelled =
            synchronized(requests) {
                areas = definitions.mapValues { Area(it.value) }
                conversions =
                    buildMap {
                        for (area in definitions.values) {
                            val type = (area.species.body as? BodySpec.Vanilla)?.type ?: continue
                            for (reason in area.convert) put(Triple(area.world, type, reason), area)
                        }
                    }
                order.clear()
                order.addAll(areas.values)
                requests.values.toList().also { requests.clear() }
            }
        slots.configureModels(services.species().all().associate { it.id to it.needsModel() })
        cancelled.forEach { it.result.complete(PopulationResult(PopulationReason.UNAVAILABLE)) }
    }

    override fun spawnPopulation(area: String): CompletionStage<PopulationResult> =
        synchronized(requests) {
            val state = areas[area]
            when {
                state == null -> {
                    CompletableFuture.completedStage(PopulationResult(PopulationReason.UNKNOWN_AREA))
                }

                scheduler.independentRegions -> {
                    CompletableFuture.completedStage(
                        PopulationResult(PopulationReason.UNAVAILABLE),
                    )
                }

                area in requests -> {
                    CompletableFuture.completedStage(PopulationResult(PopulationReason.OVER_BUDGET))
                }

                else -> {
                    Request().also { requests[area] = it }.result.minimalCompletionStage()
                }
            }
        }

    @EventHandler(priority = EventPriority.MONITOR)
    fun cancellation(event: CreatureSpawnEvent) {
        if (reservation != null && event.isCancelled) cancelled[event.entity.uniqueId] = event
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun conversion(event: CreatureSpawnEvent) {
        if (scheduler.independentRegions || conversions.isEmpty() || event.entity !is Mob) return
        val at = event.location
        val area = conversions[Triple(at.world.name, event.entityType, event.spawnReason)] ?: return
        if (area.anchors.keys.any { it.matches(at) }) {
            synchronized(requests) { requests.putIfAbsent(area.id, Request(event)) }
        }
    }

    override fun list(): List<PopulationView> = java.util.List.copyOf(areas.keys.mapNotNull(::inspect))

    override fun inspect(area: String): PopulationView? {
        val state = areas[area] ?: return null
        val habitat = state.habitat
        val active = slots.active(habitat)
        val reserved = reservation?.takeIf { it.habitat.world == habitat.world }
        return PopulationView(
            area,
            habitat.world,
            habitat.species.id.value,
            habitat.limits.target,
            habitat.limits.area,
            active,
            slots.occupied(habitat) - active,
            if (reserved?.habitat?.id == area) 1 else 0,
            slots.occupied(habitat.world) + if (reserved == null) 0 else 1,
            habitat.limits.world,
            slots.models(habitat.world) + if (reserved?.model == true) 1 else 0,
            habitat.limits.models,
            observers(habitat),
            state.evaluated,
            state.next,
            state.reason,
        )
    }

    private fun observers(area: Habitat): Int {
        val world = if (scheduler.independentRegions) null else server.getWorld(area.world)
        if (world == null) return 0
        val points = area.anchors.keys.map { it.at(world) }
        return world.players.count { player -> points.any { player.near(it, area.viewerRadius) } }
    }

    override fun metrics(): PopulationMetrics =
        PopulationMetrics(
            admitted,
            retired,
            skipped,
            synchronized(requests) { requests.size } + outstanding + wakeups.size,
            binder.degraded,
            nanos,
            (binder.lastMillis() * NANOS_PER_MILLI).toLong(),
            binder.backlog,
        )

    override fun anchor(id: UUID): PopulationAnchor? {
        val slot = slots.all[id] ?: return null
        return areas[slot.area]
            ?.habitat
            ?.anchors
            ?.keys
            ?.find { it.world == slot.world && it.name == slot.anchor }
    }

    override fun flock(id: UUID) = slots.flock(id)

    @Suppress("ReturnCount")
    fun landing(
        id: UUID,
        body: Mob,
        name: String?,
    ): Location? {
        val slot = slots.all[id] ?: return null
        val area = areas[slot.area]?.habitat ?: return null
        if (neighbor(id) !== body) return null
        val resident = binder.loaded(id) ?: return null
        if (resident.species != area.species.id || resident.profile !== area.profile) return null
        val point = area.anchors.keys.find { it.name == (name ?: slot.anchor) && it.world == slot.world } ?: return null
        val at = point.at(body.world)
        val landing = Placement(services, area, at, point, null, body)
        return at.takeIf { landing.surface() == PopulationReason.READY }
    }

    fun neighbor(id: UUID): Entity? {
        val slot = slots.all[id] ?: return null
        return binder.activeBody(id)?.takeIf { it.uniqueId == slot.body && it.world.name == slot.world }
    }

    override fun preview(area: String): PopulationReason {
        val state = areas[area] ?: return PopulationReason.UNKNOWN_AREA
        return evaluate(state, null, true).reason
    }

    fun tick() {
        val idle = order.isEmpty() && wakeups.size == 0
        if (scheduler.independentRegions || busy || idle) return
        val start = clock.nanos()
        busy = true
        try {
            if (outstanding == 0) {
                runCatching { slots.next()?.let(::considerRetirement) }
                    .onFailure { log("MAnimals: population retirement unavailable: ${it.message}") }
            }
            if (wakeups.size > 0 && !binder.degraded) {
                runCatching { wakeups.runOne() }.onFailure { log("MAnimals: population restore failed: $it") }
            } else if (order.isNotEmpty()) {
                serveArea()
            }
        } finally {
            busy = false
            nanos = clock.nanos() - start
        }
    }

    private fun serveArea() {
        val state = order.removeFirst().also(order::addLast)
        val request = synchronized(requests) { requests.remove(state.habitat.id) }
        val result =
            runCatching { evaluate(state, request?.conversion, false) }.getOrElse {
                log("MAnimals: population ${state.habitat.id}: ${it.message}")
                state.pause(now)
                PopulationResult(PopulationReason.UNAVAILABLE)
            }
        state.reason = result.reason
        state.evaluated = now
        if (result.reason == PopulationReason.OVER_BUDGET) skipped++
        request?.result?.complete(result)
    }

    private fun capacity(state: Area): PopulationReason? {
        val habitat = state.habitat
        val limits = habitat.limits
        val pending = reservation?.takeIf { it.habitat.world == habitat.world }
        val reserved = if (pending == null) 0 else 1
        val local = if (pending?.habitat?.id == habitat.id) 1 else 0
        val models = slots.models(habitat.world) + if (pending?.model == true) 1 else 0
        return when {
            !slots.available(habitat.world) -> {
                PopulationReason.UNAVAILABLE
            }

            slots.occupied(habitat) + local >= minOf(limits.target, limits.area) -> {
                PopulationReason.AREA_FULL
            }

            slots.occupied(habitat.world) + reserved >= limits.world -> {
                PopulationReason.WORLD_FULL
            }

            state.model && models >= limits.models -> {
                PopulationReason.MODEL_LIMIT
            }

            now < state.next -> {
                PopulationReason.COOLDOWN
            }

            binder.degraded -> {
                PopulationReason.OVER_BUDGET
            }

            else -> {
                null
            }
        }
    }

    @Suppress("ReturnCount")
    private fun evaluate(
        state: Area,
        conversion: CreatureSpawnEvent?,
        preview: Boolean,
    ): PopulationResult {
        val area = state.habitat
        if (scheduler.independentRegions ||
            !server.isPrimaryThread
        ) {
            return PopulationResult(PopulationReason.UNAVAILABLE)
        }
        val world =
            server.getWorld(area.world)?.takeIf { it.name == area.world }
                ?: return PopulationResult(PopulationReason.NO_WORLD)
        capacity(state)?.let { return PopulationResult(it) }
        val native = conversion?.entity as? Mob
        if (conversion?.isCancelled == true || native?.convertible() == false) {
            return PopulationResult(PopulationReason.PROTECTED)
        }
        val anchors = candidates(area, world, native)
        if (anchors.isEmpty()) return PopulationResult(PopulationReason.NO_VIEWER)
        var reason = PopulationReason.NO_VIEWER
        val breed = if (preview) area.breeds.keys.firstOrNull() else area.breeds.pick()
        repeat(minOf(MAX_PROBES, anchors.size)) {
            val anchor = if (preview) anchors.keys.first() else checkNotNull(anchors.pick())
            anchors.remove(anchor)
            val at = native?.location ?: anchor.at(world)
            val plan = Placement(services, area, at, anchor, breed, native)
            reason = plan.check()
            if (reason == PopulationReason.READY) {
                if (preview) return PopulationResult(reason)
                return admit(state, plan, conversion)
            }
        }
        return PopulationResult(reason)
    }

    private fun candidates(
        area: Habitat,
        world: World,
        native: Mob?,
    ): MutableMap<PopulationAnchor, Int> {
        val players = world.players
        val here = native?.location
        return area.anchors
            .filterKeys { anchor ->
                val at = anchor.at(world)
                val matches = here == null || anchor.matches(here)
                matches && players.any { it.near(at, area.viewerRadius) }
            }.toMutableMap()
    }

    private fun <T> Map<T, Int>.pick(): T? {
        var value = random.nextDouble() * values.sumOf { it.toDouble() }
        return entries
            .firstOrNull {
                value -= it.value
                value < 0
            }?.key
    }

    @Suppress("ReturnCount")
    private fun admit(
        state: Area,
        plan: Placement,
        conversion: CreatureSpawnEvent?,
    ): PopulationResult {
        val area = state.habitat
        val limits = area.limits
        reservation = state
        try {
            if (state.group == 0) {
                state.group = limits.group.first + random.nextInt(limits.group.last - limits.group.first + 1)
                state.leader = null
            }
            val confirm = { placement: SpawnedAnimal ->
                binder.goals.confirm(plan.native) { confirm(state, plan, conversion, placement) }
            }
            val spawned =
                spawner.populate(area.species.id, plan.at, area.profile.id, plan.breed, plan.native, confirm) {
                    valid(state, plan, conversion)
                }
            if (spawned == null) {
                state.pause(now)
                return PopulationResult(PopulationReason.REJECTED)
            }
            val id = spawned.animal.id
            if (binder.activeBody(id) !== spawned.body || areas[area.id] !== state) {
                state.pause(now)
                return PopulationResult(PopulationReason.REJECTED)
            }
            admitted++
            // A listener can release another slot and end the group during placement.
            if (state.group > 0 && --state.group == 0) state.pause(now)
            return PopulationResult(PopulationReason.SPAWNED, id)
        } finally {
            reservation = null
            cancelled.clear()
        }
    }

    private fun confirm(
        state: Area,
        plan: Placement,
        conversion: CreatureSpawnEvent?,
        spawned: SpawnedAnimal,
    ): Boolean {
        val body = spawned.body
        // A cancelled spawn never entered the world. An unobserved disappearance can still be an unload.
        if (!body.isValid && cancelled[body.uniqueId]?.isCancelled == true) return false
        val approval =
            runCatching {
                spawner.bindPopulation(spawned)
                valid(state, plan, conversion, body) && present(plan, spawned)
            }
        val confirmed = approval.getOrDefault(false)
        val id = spawned.animal.id
        val persistent = binder.loaded(id)?.profile?.lifecycle == AnimalLifecycle.PERSISTENT
        val restored = runCatching { !confirmed && conversion != null && restoreNative(spawned) }
        if (!persistent && !restored.getOrDefault(false) && body.hasIndividual) {
            commit(state, plan, conversion, spawned)
        }
        if (!confirmed && conversion == null && !persistent) retireRejected(spawned)
        restored.getOrThrow()
        return approval.getOrThrow()
    }

    private fun restoreNative(spawned: SpawnedAnimal) =
        !reserved(spawned.animal.id) && spawner.matches(spawned) && binder.undoConversion(spawned)

    private fun retireRejected(spawned: SpawnedAnimal) {
        if (!spawned.body.isValid) return
        val id = spawned.animal.id
        binder.retireIf(id) {
            it === spawned.body && it.isValid && binder.loaded(id)?.profile === spawned.animal.profile &&
                !reserved(id) && spawner.matches(spawned)
        }
    }

    private fun commit(
        state: Area,
        plan: Placement,
        conversion: CreatureSpawnEvent?,
        spawned: SpawnedAnimal,
    ) {
        val area = state.habitat
        val id = spawned.animal.id
        val source = conversion?.spawnReason?.name ?: "POPULATION"
        val group = state.leader ?: id.also { state.leader = it }
        slots.admit(
            Slot(
                id,
                spawned.body.uniqueId,
                area.world,
                area.id,
                plan.anchor.name,
                state.model,
                source,
                group,
                area.species.id,
            ),
            plan.at.world,
        )
        reservation = null
    }

    private fun present(
        plan: Placement,
        spawned: SpawnedAnimal,
    ): Boolean {
        val body = spawned.body
        val id = spawned.animal.id
        return body.isValid && !body.isDead && body.world == plan.at.world &&
            body.location.distanceSquared(plan.at) == 0.0 && binder.activeBody(id) === body &&
            binder.loaded(id)?.profile === plan.area.profile && !reserved(id) && spawner.matches(spawned) &&
            (plan.area.species.body !is BodySpec.Carrier || binder.readyForAdmission(spawned.animal, body))
    }

    private fun valid(
        state: Area,
        plan: Placement,
        conversion: CreatureSpawnEvent?,
        placed: Entity? = null,
    ): Boolean {
        if (conversion?.isCancelled == true || plan.check(placed) != PopulationReason.READY) return false
        return areas[plan.area.id] === state && server.getWorld(plan.area.world) === plan.at.world && !binder.degraded
    }

    @Suppress("ReturnCount")
    private fun considerRetirement(slot: Slot) {
        val area = areas[slot.area] ?: return
        val body = binder.activeBody(slot.id) ?: return
        if (slot.pending || !hidden(body, slot, area)) return
        if (now < slot.retryAt || slot.failures >= MAX_RETRIES) return
        slot.pending = true
        outstanding++
        binder.retireIf(slot.id) { hidden(it, slot, area) }.whenComplete { result, _ ->
            scheduler.runGlobal {
                outstanding--
                slot.pending = false
                if (result == RetirementResult.RETIRED) {
                    retired++
                    area.reason = PopulationReason.RETIRED
                } else {
                    slot.failures++
                    slot.retryAt = now + area.habitat.limits.delay
                    val protected = result == RetirementResult.PROTECTED
                    area.reason = if (protected) PopulationReason.PROTECTED else PopulationReason.UNAVAILABLE
                }
            }
        }
    }

    @Suppress("ReturnCount")
    private fun hidden(
        body: Entity,
        slot: Slot,
        state: Area,
    ): Boolean {
        val area = state.habitat
        if (areas[slot.area] !== state || slots.all[slot.id] !== slot || body.uniqueId != slot.body) return false
        if (body.world.name != slot.world || area.world != slot.world) return false
        val at = body.location
        if (!body.isValid || !at.isChunkLoaded || reserved(slot.id)) return false
        val data = binder.loaded(slot.id) ?: return false
        if (data.profile !== area.profile || data.species != area.species.id) return false
        val visible =
            body.world.players.any { it.near(at, area.limits.deactivate.toDouble()) } || body.trackedBy.isNotEmpty()
        if (visible) slot.failures = 0
        return !visible
    }

    private fun reserved(id: UUID) = binder.storing(id) || services.companions()?.managed(id) == true
}
