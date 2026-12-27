package dev.roxandi.manimals.modules.reproduction

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent
import dev.roxandi.manimals.api.Imprint
import dev.roxandi.manimals.api.IncubationSpec
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.api.Parents
import dev.roxandi.manimals.api.providers.ItemProviders
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Entity
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockDispenseEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal open class EggProtection : Listener {
    @EventHandler(priority = EventPriority.HIGHEST)
    fun interacted(event: PlayerInteractEvent) {
        if (event.action in setOf(Action.RIGHT_CLICK_AIR, Action.RIGHT_CLICK_BLOCK) &&
            event.item?.let(::data) != null
        ) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun dispensed(event: BlockDispenseEvent) {
        if (data(event.item) != null) event.isCancelled = true
    }

    protected fun data(stack: ItemStack): FertileEgg? =
        try {
            stack.itemMeta?.persistentDataContainer?.egg()
        } catch (_: IllegalArgumentException) {
            null
        }
}

@Suppress("TooManyFunctions", "ReturnCount")
internal class FertileEggs(
    private val plugin: Plugin,
    private val services: MAnimals,
    private val items: ItemProviders,
    private val nextTick: (Entity, Long, () -> Unit) -> Unit,
    private val nearbyEntities: (Location, Double) -> Collection<Entity>,
    private val birth: (NamespacedId, Parents, Location, Offspring, Imprint?, String) -> Boolean,
) : EggProtection() {
    private val eggs = ConcurrentHashMap<UUID, Any>()

    fun start(forEachLoaded: ((Entity) -> Unit) -> Unit) {
        plugin.server.pluginManager.registerEvents(this, plugin)
        forEachLoaded { if (it is Item) track(it) }
    }

    fun stop() {
        HandlerList.unregisterAll(this)
        eggs.clear()
    }

    fun lay(
        where: Location,
        config: IncubationSpec,
        egg: FertileEgg,
    ): Boolean {
        val item = items.item(config.egg, 1) ?: return false
        if (!save(item, egg)) return false
        val entity = where.world.dropItem(where, item) { it.isUnlimitedLifetime = true }
        return entity.isValid
    }

    @EventHandler
    fun added(event: EntityAddToWorldEvent) {
        (event.entity as? Item)?.let(::track)
    }

    @EventHandler
    fun removed(event: EntityRemoveFromWorldEvent) {
        if (event.entity is Item) eggs.remove(event.entity.uniqueId)
    }

    private fun track(item: Item) {
        if (data(item.itemStack) == null) return
        val token = Any()
        if (eggs.putIfAbsent(item.uniqueId, token) != null) return
        item.isUnlimitedLifetime = true
        advance(item, token, services.gameTick())
    }

    private fun advance(
        item: Item,
        token: Any,
        since: Long,
    ) {
        nextTick(item, EACH_SECOND) {
            if (eggs[item.uniqueId] == token && item.isValid) {
                val now = services.gameTick()
                if (update(item, (now - since).coerceAtLeast(0))) {
                    advance(item, token, now)
                } else {
                    eggs.remove(item.uniqueId, token)
                }
            }
        }
    }

    private fun update(
        item: Item,
        elapsed: Long,
    ): Boolean {
        val stack = item.itemStack
        val egg = data(stack) ?: return false
        val policy = services.profiles()
        if (policy != null && policy.resolve(egg.profile, egg.species)?.allows("reproduction") != true) return true
        val config =
            services
                .species()
                .get(egg.breedingSpecies)
                ?.reproduction
                ?.incubation ?: return true
        val where = item.location
        val next =
            egg.incubation.advance(
                elapsed,
                warm(where, config, egg.breedingSpecies),
                config.duration,
                config.coldLimit,
            )
        when {
            next.spoiled(config.coldLimit) -> item.remove()

            next.ready(config.duration) &&
                birth(
                    egg.species,
                    Parents(egg.sire, egg.dam),
                    where,
                    egg.inherited,
                    imprint(where, egg.species, config),
                    egg.profile,
                )
            -> item.remove()

            next != egg.incubation -> if (save(stack, egg.copy(incubation = next))) item.itemStack = stack
        }
        return item.isValid
    }

    private fun warm(
        where: Location,
        config: IncubationSpec,
        species: NamespacedId,
    ): Boolean {
        if (!config.needsWarmth) return true
        val below = where.block.getRelative(BlockFace.DOWN)
        val brooding =
            nearbyEntities(where, BROOD_RADIUS).any { entity ->
                val animal = services.animals().get(entity)
                animal?.species == species && services.control().inState(animal, "activity/brood/sit")
            }
        if (brooding) return true
        return when (services.control().stationAt(below.location)?.path) {
            "incubator" -> {
                true
            }

            "nest" -> {
                isHeatSource(below, config) ||
                    BlockFace.entries
                        .filter { it in HEAT_NEIGHBOURS }
                        .any { face ->
                            val target =
                                below.location.add(
                                    face.modX.toDouble(),
                                    face.modY.toDouble(),
                                    face.modZ.toDouble(),
                                )
                            val x = target.blockX shr CHUNK_SHIFT
                            val z = target.blockZ shr CHUNK_SHIFT
                            plugin.server.isOwnedByCurrentRegion(target.world, x, z) &&
                                target.world.isChunkLoaded(x, z) &&
                                isHeatSource(target.block, config)
                        }
            }

            else -> {
                false
            }
        }
    }

    private fun isHeatSource(
        block: Block,
        spec: IncubationSpec,
    ): Boolean = spec.warmth.any { items.get(it.provider)?.blockIdAt(block) == it.id }

    private fun imprint(
        where: Location,
        species: NamespacedId,
        config: IncubationSpec,
    ): Imprint? =
        nearbyEntities(where, config.imprintRadius)
            .filterIsInstance<Player>()
            .filter { plugin.server.isOwnedByCurrentRegion(it) }
            .filter { it.location.distanceSquared(where) <= config.imprintRadius * config.imprintRadius }
            .minByOrNull { it.location.distanceSquared(where) }
            ?.let { player ->
                Imprint(
                    player.uniqueId,
                    config.imprintTrust,
                    services.species().get(species)?.imprinting == true,
                )
            }

    private fun save(
        stack: ItemStack,
        egg: FertileEgg,
    ): Boolean =
        stack.editMeta { meta ->
            meta.persistentDataContainer.writeEgg(egg)
            meta.setMaxStackSize(1)
        }
}

private const val EACH_SECOND = 20L
private const val BROOD_RADIUS = 1.0
private const val CHUNK_SHIFT = 4
private val HEAT_NEIGHBOURS = listOf(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST, BlockFace.DOWN)
