package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ModelReadiness
import dev.roxandi.manimals.api.ModelStatus
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.engine.life.StageAge
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import org.bukkit.plugin.Plugin
import java.util.UUID

/** One publication for the backend and its client evidence, including callbacks from the model thread. */
@Suppress("TooManyFunctions")
internal class ModelAccess(
    private val plugin: Plugin,
    private val species: Species,
    private val radius: () -> Double,
) : ModelReadiness,
    Listener {
    private data class State(
        val backend: ModelBackend? = null,
        val pack: UUID? = null,
        val players: Map<UUID, ModelStatus> = emptyMap(),
        val version: Any = Any(),
        val viewerVersion: Any = Any(),
    ) {
        val hasViewer = players.containsValue(ModelStatus.READY)

        fun nearby(
            at: Location,
            radius: Double,
        ): ModelStatus {
            if (pack == null) return ModelStatus.PACK_UNCONFIGURED
            var result = ModelStatus.UNKNOWN
            for (viewer in at.world.players) {
                val status = players[viewer.uniqueId]
                if (status != null && viewer.eligibleViewer() &&
                    viewer.location.distanceSquared(at) <= radius * radius
                ) {
                    result = status
                    if (result == ModelStatus.READY) break
                }
            }
            return result
        }
    }

    @Volatile
    private var state = State()
    val version: Any get() = state.version
    override val packId: UUID? get() = state.pack
    val backend: ModelBackend? get() = state.backend
    val viewerVersion: Any get() = state.viewerVersion
    val hasViewer: Boolean get() = state.hasViewer

    // BetterModel registers a native hide policy even when a viewer's model spawn is cancelled.
    val allReady: Boolean
        get() {
            val current = state
            return current.hasViewer &&
                plugin.server.onlinePlayers.all { current.players[it.uniqueId] == ModelStatus.READY }
        }

    @Volatile
    var cleanup: ModelBackend? = null
        private set

    @Synchronized
    fun configure(id: UUID?) {
        if (state.pack != id) state = State(backend, id)
    }

    @Synchronized
    fun replace(models: ModelBackend?) {
        if (models != null) cleanup = models
        state = State(models, packId)
    }

    @Synchronized
    @EventHandler(priority = EventPriority.MONITOR)
    fun response(event: PlayerResourcePackStatusEvent) {
        if (event.getID() != packId) return
        val status =
            when (event.status) {
                Status.SUCCESSFULLY_LOADED -> ModelStatus.READY
                Status.ACCEPTED, Status.DOWNLOADED -> ModelStatus.PENDING
                Status.DECLINED -> ModelStatus.DECLINED
                else -> ModelStatus.FAILED
            }
        val id = event.player.uniqueId
        val previous = pack(id)
        if (previous == status) return
        val changed = previous == ModelStatus.READY || status == ModelStatus.READY
        val next = if (changed) Any() else viewerVersion
        state = state.copy(players = state.players + (id to status), viewerVersion = next)
    }

    @Synchronized
    @EventHandler
    fun join(event: PlayerJoinEvent) {
        if (hasViewer && pack(event.player.uniqueId) != ModelStatus.READY) state = state.copy(viewerVersion = Any())
    }

    @Synchronized
    @EventHandler
    fun quit(event: PlayerQuitEvent) {
        state = state.copy(players = state.players - event.player.uniqueId, viewerVersion = Any())
    }

    override fun pack(viewer: UUID): ModelStatus {
        val current = state
        if (current.pack == null) return ModelStatus.PACK_UNCONFIGURED
        return current.players[viewer] ?: ModelStatus.UNKNOWN
    }

    override fun check(
        species: NamespacedId,
        breed: String?,
        viewer: UUID,
    ): ModelStatus = diagnose(species, breed, viewer)

    fun diagnose(
        species: NamespacedId,
        breed: String?,
        viewer: UUID?,
    ): ModelStatus {
        val spec = this.species.get(species)
        if (spec == null || !spec.hasBreed(breed)) return ModelStatus.INVALID_SPECIES_OR_BREED
        val selected = spec.breeds[breed]
        val age = spec.startStage()?.let(::StageAge)
        val variants = spec.variants.keys + selected?.variants.orEmpty().keys + null
        return check(spec, viewer, variants.map { spec.look(selected, age, 1.0, variant = it) })
    }

    override fun check(
        animal: Animal,
        viewer: UUID,
    ): ModelStatus = diagnose(animal, viewer)

    fun diagnose(
        animal: Animal,
        viewer: UUID?,
    ): ModelStatus {
        val spec = species.get(animal.species)
        if (spec == null || !spec.hasBreed(animal.breed)) return ModelStatus.INVALID_SPECIES_OR_BREED
        return check(spec, viewer, listOf(spec.currentLook(animal)))
    }

    private fun check(
        spec: CompiledSpecies,
        viewer: UUID?,
        looks: List<Look>,
    ): ModelStatus {
        val before = state
        val issue = looks.firstNotNullOfOrNull(before.backend::missing)
        val noViewer = if (before.pack == null) ModelStatus.PACK_UNCONFIGURED else ModelStatus.UNKNOWN
        val result = issue ?: viewer?.let(::pack) ?: noViewer
        return when {
            before !== state || species.get(spec.id) !== spec -> ModelStatus.STALE
            spec.body is BodySpec.Vanilla && (result != ModelStatus.READY || !allReady) -> ModelStatus.VANILLA
            else -> result
        }
    }

    fun admit(
        data: Animal,
        location: Location,
    ): ModelStatus {
        val spec = species.get(data.species)
        if (spec == null || spec.body !is BodySpec.Carrier || !spec.hasBreed(data.breed)) {
            return ModelStatus.INVALID_SPECIES_OR_BREED
        }
        val before = state
        val result = before.backend.missing(spec.currentLook(data)) ?: before.nearby(location, radius())
        return if (before === state && species.get(data.species) === spec) result else ModelStatus.STALE
    }

    fun show(
        body: Entity,
        drawn: Boolean,
    ) {
        body.isVisibleByDefault = false
        for (player in plugin.server.onlinePlayers) {
            if (!plugin.server.isOwnedByCurrentRegion(player)) continue
            if (drawn && pack(player.uniqueId) == ModelStatus.READY) {
                player.showEntity(plugin, body)
            } else {
                player.hideEntity(plugin, body)
            }
        }
    }
}

internal fun ModelAccess.canDraw(body: Entity): Boolean = if (body.isCarrier) hasViewer else allReady

internal fun Player.eligibleViewer(): Boolean =
    server.isOwnedByCurrentRegion(this) && isOnline && isValid && !isDead && gameMode != GameMode.SPECTATOR

internal fun ModelBackend?.missing(look: Look): ModelStatus? =
    assetIssue(look.model) ?: look.textures?.let { assetIssue(it, ModelStatus.MISSING_TEXTURES) }

@Suppress("TooGenericExceptionCaught")
internal fun ModelBackend?.assetIssue(
    name: String?,
    absent: ModelStatus = ModelStatus.MISSING_MODEL,
): ModelStatus? {
    if (this == null) return ModelStatus.BACKEND_UNAVAILABLE
    return try {
        if (name?.let(::modelId)?.let(::hasModel) == true) null else absent
    } catch (_: RuntimeException) {
        ModelStatus.BACKEND_UNAVAILABLE
    }
}

private fun CompiledSpecies.hasBreed(breed: String?): Boolean = breed == null || breed in breeds

private fun CompiledSpecies.currentLook(data: Animal): Look =
    look(
        breeds[data.breed],
        growth()?.age(data.stage, (data as? Individual)?.stageTicks ?: 0L),
        1.0,
        skins[data.skin],
        data.variant,
    )
