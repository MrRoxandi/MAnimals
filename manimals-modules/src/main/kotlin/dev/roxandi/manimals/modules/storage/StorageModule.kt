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
    private val load: (ByteArray, Location) -> Entity? = { data, at ->
        Bukkit.getUnsafe().deserializeEntity(data, at.world, true).takeIf { it.spawnAt(at) }
    },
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

    override fun release(
        item: ItemStack,
        at: Location,
    ): Animal? {
        val token = token(item) ?: return null
        val entry = services.storedAnimals()?.take(token) ?: return null
        val animal = runCatching { load(entry.data, at) }.getOrNull()?.let(services.animals()::get)
        // The row is gone; if the server refused the spawn, put it back so the item still works.
        if (animal == null) services.storedAnimals()?.put(entry)
        return animal
    }

    @EventHandler
    public fun used(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.hand != EquipmentSlot.HAND) return
        val item = event.item ?: return
        if (token(item) == null) return
        event.isCancelled = true
        val block = event.clickedBlock ?: return
        val at = block.getRelative(event.blockFace).location.add(HALF, 0.0, HALF)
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
