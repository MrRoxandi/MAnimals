package dev.roxandi.manimals.core.population

import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.AnimalDematerialized
import dev.roxandi.manimals.api.AnimalLifecycle
import dev.roxandi.manimals.api.AnimalMaterialized
import dev.roxandi.manimals.api.AnimalProfileChanged
import dev.roxandi.manimals.api.DematerializationCause
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.behavior.MAX_FLOCK_SIZE
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.world.WorldLoadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.persistence.PersistentDataType
import java.util.UUID

private const val PREFIX = "population/"
private const val FIELDS = 6
private const val GROUP_INDEX = 5

internal class Slot(
    val id: UUID,
    val body: UUID,
    val world: String,
    val area: String,
    val anchor: String,
    val model: Boolean,
    val source: String,
    val group: UUID,
) {
    val key = NamespacedKey("manimals", "$PREFIX$id")
    var pending = false
    var retryAt = 0L
    var failures = 0
}

/** Only explicit admissions acquire a slot. Dormant reservations never retain an entity or a chunk. */
@Suppress("TooManyFunctions")
internal class PopulationSlots(
    private val server: Server,
    private val binder: AnimalBinder,
    private val changed: (String) -> Unit,
) : Listener {
    val all = mutableMapOf<UUID, Slot>()
    private val active = linkedMapOf<UUID, Slot>()
    private val blocked = mutableSetOf<String>()
    private val byArea = mutableMapOf<Pair<String, String>, Int>()
    private val awake = mutableMapOf<Pair<String, String>, Int>()
    private val bodies = mutableMapOf<String, Int>()
    private val models = mutableMapOf<String, Int>()
    private var modeled = emptySet<String>()
    private val groups = mutableMapOf<UUID, MutableSet<UUID>>()

    private fun Slot.needsModel() = model || area in modeled

    fun configureModels(areas: Set<String>) {
        modeled = areas
        models.clear()
        for (slot in all.values) if (slot.needsModel()) models.merge(slot.world, 1, Int::plus)
    }

    fun flock(id: UUID): List<UUID> {
        val group = active[id]?.group ?: return emptyList()
        return java.util.List.copyOf(groups[group].orEmpty().filter { it in active }.take(MAX_FLOCK_SIZE))
    }

    fun occupied(area: Habitat) = byArea[area.world to area.id] ?: 0

    fun active(area: Habitat) = awake[area.world to area.id] ?: 0

    fun occupied(world: String) = bodies[world] ?: 0

    fun models(world: String) = models[world] ?: 0

    private fun track(slot: Slot) {
        if (all.putIfAbsent(slot.id, slot) != null) return
        byArea.merge(slot.world to slot.area, 1, Int::plus)
        bodies.merge(slot.world, 1, Int::plus)
        if (slot.needsModel()) models.merge(slot.world, 1, Int::plus)
        groups.getOrPut(slot.group) { linkedSetOf() }.add(slot.id)
        activate(slot)
    }

    private fun activate(slot: Slot) {
        if (binder.activeBody(slot.id)?.uniqueId != slot.body) return
        if (active.putIfAbsent(slot.id, slot) == null) awake.merge(slot.world to slot.area, 1, Int::plus)
    }

    private fun deactivate(id: UUID) {
        val slot = active.remove(id) ?: return
        awake.computeIfPresent(slot.world to slot.area) { _, n -> (n - 1).takeIf { it > 0 } }
    }

    fun available(world: String) = world !in blocked

    fun next(): Slot? {
        val slot = active.values.firstOrNull() ?: return null
        active.remove(slot.id)
        active[slot.id] = slot
        return slot
    }

    fun admit(
        slot: Slot,
        world: World,
    ) {
        track(slot)
        val value = listOf(slot.body, slot.area, slot.anchor, slot.model, slot.source, slot.group).joinToString("\n")
        world.persistentDataContainer.set(slot.key, PersistentDataType.STRING, value)
    }

    @EventHandler
    fun loaded(event: WorldLoadEvent) = restore(event.world)

    fun restore(world: World) {
        val data = world.persistentDataContainer
        for (key in data.keys) {
            if (key.namespace != "manimals" || !key.key.startsWith(PREFIX)) continue
            runCatching {
                val id = UUID.fromString(key.key.removePrefix(PREFIX))
                val fields = checkNotNull(data.get(key, PersistentDataType.STRING)).split('\n')
                require(fields.size == FIELDS)
                val (body, area, anchor, model, source) = fields
                val group = UUID.fromString(fields[GROUP_INDEX])
                val bodyId = UUID.fromString(body)
                track(Slot(id, bodyId, world.name, area, anchor, model.toBooleanStrict(), source, group))
            }.onFailure { blocked.add(world.name) }
        }
    }

    @EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.MONITOR)
    fun unloaded(event: WorldUnloadEvent) {
        val name = event.world.name
        all.values.filter { it.world == name }.forEach { groups.remove(it.group) }
        all.values.removeIf { it.world == name }
        active.values.removeIf { it.world == name }
        blocked.remove(name)
        byArea.keys.removeIf { it.first == name }
        awake.keys.removeIf { it.first == name }
        bodies.remove(name)
        models.remove(name)
    }

    @EventHandler
    fun changed(event: AnimalProfileChanged) {
        if (event.current.lifecycle == AnimalLifecycle.PERSISTENT) release(event.id)
    }

    @EventHandler
    fun death(event: AnimalDeathEvent) {
        // Frozen bodies have already dematerialized before their terminal death.
        release(event.animal.id)
    }

    @EventHandler
    fun bound(event: AnimalMaterialized) {
        val slot = all[event.id] ?: return
        if (slot.body == event.bodyId) activate(slot)
    }

    @EventHandler
    fun unbound(event: AnimalDematerialized) {
        if (all[event.id]?.body != event.bodyId) return
        deactivate(event.id)
        if (event.cause == DematerializationCause.RETIRE || event.cause == DematerializationCause.DEATH) {
            release(event.id)
        }
    }

    private fun release(id: UUID) {
        val slot = all.remove(id) ?: return
        deactivate(id)
        groups.computeIfPresent(slot.group) { _, ids -> ids.also { it.remove(id) }.takeIf { it.isNotEmpty() } }
        byArea.computeIfPresent(slot.world to slot.area) { _, n -> (n - 1).takeIf { it > 0 } }
        bodies.computeIfPresent(slot.world) { _, n -> (n - 1).takeIf { it > 0 } }
        if (slot.needsModel()) models.computeIfPresent(slot.world) { _, n -> (n - 1).takeIf { it > 0 } }
        server.getWorld(slot.world)?.persistentDataContainer?.remove(slot.key)
        changed(slot.area)
    }
}
