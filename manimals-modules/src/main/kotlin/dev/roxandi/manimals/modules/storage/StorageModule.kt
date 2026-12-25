package dev.roxandi.manimals.modules.storage

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Storage
import dev.roxandi.manimals.api.StoredAnimal
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.util.UUID

/** Keeps an animal in an item that lets it out once (R-OWN-03). */
@Suppress("ReturnCount", "DEPRECATION")
public class StorageModule(
    private val services: MAnimals,
    private val plugin: Plugin,
    private val material: Material = Material.SADDLE,
    private val save: (Entity) -> ByteArray = { Bukkit.getUnsafe().serializeEntity(it) },
    private val load: (ByteArray, Location) -> Entity = { data, at ->
        Bukkit.getUnsafe().deserializeEntity(data, at.world, true)
    },
    private val spawn: (Entity, Location) -> Boolean = { entity, at -> entity.spawnAt(at) },
) : AnimalModule,
    Storage,
    Listener {
    override val id: NamespacedId = NamespacedId.of("storage")
    override val requires: Set<NamespacedId> = setOf(NamespacedId.of("ownership"))

    private val key = NamespacedKey(plugin, "stored")

    override fun onEnable(snapshot: ContentSnapshot) {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onDisable() = HandlerList.unregisterAll(this as Listener)

    override fun store(
        animal: Animal,
        player: Player,
    ): ItemStack? {
        val table = services.storedAnimals() ?: return null
        val body = services.control().body(animal) ?: return null
        if (services.ownership()?.can(animal, player.uniqueId, AccessRights.MANAGE) != true) return null
        val token = UUID.randomUUID()
        val name =
            body.customName()?.let {
                net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                    .plainText()
                    .serialize(it)
            }
        services.control().save(animal)
        val entry = StoredAnimal(token, player.uniqueId, animal.species, name, save(body), services.gameTick())
        if (!table.put(entry)) return null
        body.remove()
        return item(token, animal.species, name).also {
            player.inventory.addItem(it).values.forEach { rest ->
                player.world.dropItem(player.location, rest)
            }
        }
    }

    override fun token(item: ItemStack): UUID? =
        item
            .takeIf { it.type == material && it.hasItemMeta() }
            ?.itemMeta
            ?.persistentDataContainer
            ?.get(key, PersistentDataType.STRING)
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }

    private val releasing =
        java.util.concurrent.ConcurrentHashMap
            .newKeySet<UUID>()

    override fun release(
        item: ItemStack,
        at: Location,
    ): Animal? {
        val token = token(item) ?: return null
        if (!plugin.server.isOwnedByCurrentRegion(at.world, at.blockX shr CHUNK_SHIFT, at.blockZ shr CHUNK_SHIFT)) {
            return null
        }
        if (!releasing.add(token)) return null
        return try {
            runCatching { restore(token, at) }
                .onFailure { plugin.logger.warning("Cannot release $token: ${it.message}") }
                .getOrNull()
        } finally {
            releasing.remove(token)
        }
    }

    private fun restore(
        token: UUID,
        at: Location,
    ): Animal? {
        val table = services.storedAnimals() ?: return null
        val entry = table.get(token) ?: return null
        val pending = entry.pending
        if (pending != null) {
            val (id, world, x, z) = pending.split(':')
            val previous = plugin.server.getWorld(UUID.fromString(world)) ?: return null
            // An inaccessible earlier attempt is not evidence that the body is missing.
            if (!plugin.server.isOwnedByCurrentRegion(previous, x.toInt(), z.toInt())) return null
            val uuid = UUID.fromString(id)
            // Entity data may not have loaded yet even when the terrain is available.
            val body =
                plugin.server.getEntity(uuid) ?: previous
                    .getChunkAt(x.toInt(), z.toInt())
                    .entities
                    .firstOrNull { it.uniqueId == uuid }
            if (body != null) {
                if (!plugin.server.isOwnedByCurrentRegion(body)) return null
                return services.animals().get(body)?.takeIf { table.confirm(token, pending) }
            }
            // Once spawning began, a missing body may have moved, unloaded or died with its cargo.
            if (pending.endsWith(SPAWNING)) {
                plugin.logger.warning("Cannot verify release of $token ($pending); keeping the snapshot for recovery")
                return null
            }
        }
        val body = load(entry.data, at)
        val attempt = "${body.uniqueId}:${at.world.uid}:${at.chunk.x}:${at.chunk.z}$SPAWNING"
        if (!table.claim(token, pending, attempt)) return null
        if (!spawn(body, at)) {
            table.claim(token, attempt, null)
            return null
        }
        return services.animals().get(body)?.takeIf { table.confirm(token, attempt) }
    }

    @EventHandler
    public fun used(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.hand != EquipmentSlot.HAND) return
        val item = event.item ?: return
        if (token(item) == null) return
        event.isCancelled = true
        val block = event.clickedBlock ?: return
        val face = event.blockFace
        val at = block.location.add(face.modX + HALF, face.modY.toDouble(), face.modZ + HALF)
        if (release(item, at) != null) item.amount -= 1
    }

    private fun item(
        token: UUID,
        species: NamespacedId,
        name: String?,
    ): ItemStack =
        ItemStack(material).apply {
            editMeta {
                it.persistentDataContainer.set(key, PersistentDataType.STRING, token.toString())
                it.displayName(Component.text(name ?: species.path))
            }
        }
}

private const val HALF = 0.5
private const val CHUNK_SHIFT = 4
private const val SPAWNING = ":spawning"
