package dev.roxandi.manimals.modules.storage

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.OwnershipLifecycle
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.Storage
import dev.roxandi.manimals.api.StoredAnimal
import dev.roxandi.manimals.api.StoredAnimals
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
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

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
    private val runAsync: (() -> Unit) -> Unit = { it() },
    private val schedule: (Location, () -> Unit) -> Unit = { _, task -> task() },
) : AnimalModule,
    Storage,
    Listener {
    override val id: NamespacedId = NamespacedId.of("storage")
    override val requires: Set<NamespacedId> = setOf(NamespacedId.of("ownership"))

    private val key = NamespacedKey(plugin, "stored")
    private val storing = ConcurrentHashMap.newKeySet<UUID>()
    private val releasing = ConcurrentHashMap.newKeySet<UUID>()
    private val claims = ReleaseClaims()

    override fun onEnable(snapshot: ContentSnapshot) {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onDisable() {
        HandlerList.unregisterAll(this as Listener)
        releasing.clear()
        storing.clear()
        claims.close { plugin.logger.warning(it) }
    }

    public val isStoring: (UUID) -> Boolean = storing::contains

    public fun storeAsync(
        animal: Animal,
        player: Player,
        state: () -> Any?,
        done: (Boolean) -> Unit,
    ) {
        val body = services.control().body(animal) ?: return done(false)
        val table = services.storedAnimals() ?: return done(false)
        val attempt = StoreAttempt(animal, player, body)
        if (animal.id in storing || !attempt.allowed()) return done(false)
        val at = body.location
        val entry = attempt.snapshot()
        val savedState = state() ?: return done(false)
        val cargo = attempt.cargo()?.map { it?.clone() }
        if (!storing.add(animal.id)) return done(false)
        CompletableFuture
            .supplyAsync({ table.put(entry) }, Executor { runAsync(it::run) })
            .whenCompleteAsync({ saved, failure ->
                if (failure != null) plugin.logger.warning("Cannot store ${animal.id}: ${failure.message}")
                val active = storing.remove(animal.id)
                val ok =
                    saved == true && active && attempt.allowed() &&
                        state() == savedState && attempt.cargo() == cargo
                if (ok) {
                    attempt.deliver(entry)
                } else if (saved == true) {
                    runAsync { table.take(entry.token) }
                }
                done(ok)
            }, Executor { schedule(at, it::run) })
    }

    override fun store(
        animal: Animal,
        player: Player,
    ): ItemStack? {
        val table = services.storedAnimals() ?: return null
        val body = services.control().body(animal) ?: return null
        val attempt = StoreAttempt(animal, player, body)
        if (animal.id in storing || !attempt.allowed()) return null
        val entry = attempt.snapshot()
        if (!table.put(entry)) return null
        return attempt.deliver(entry)
    }

    private inner class StoreAttempt(
        val animal: Animal,
        val player: Player,
        val body: Entity,
    ) {
        private val policy = services.control().profile(animal)

        fun allowed(): Boolean =
            plugin.server.isOwnedByCurrentRegion(body) && plugin.server.isOwnedByCurrentRegion(player) &&
                services.companions()?.managed(animal.id) != true &&
                policy?.allows("storage") == true && services.control().profile(animal) === policy &&
                body.isValid && player.isOnline && services.control().body(animal) === body &&
                services.ownership()?.can(animal, player.uniqueId, AccessRights.MANAGE) == true

        fun cargo(): List<ItemStack?>? = (body as? InventoryHolder)?.inventory?.contents?.asList()

        fun snapshot(): StoredAnimal {
            val name =
                body.customName()?.let {
                    net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                        .plainText()
                        .serialize(it)
                }
            services.control().save(animal)
            return StoredAnimal(
                UUID.randomUUID(),
                player.uniqueId,
                animal.species,
                name,
                save(body),
                services.gameTick(),
            )
        }

        fun deliver(entry: StoredAnimal): ItemStack {
            val item = ItemStack(material)
            item.editMeta {
                it.persistentDataContainer.set(key, PersistentDataType.STRING, entry.token.toString())
                it.displayName(Component.text(entry.name ?: entry.species.path))
            }
            body.remove()
            (services.ownership() as? OwnershipLifecycle)?.detached(animal.id, OwnerStatus.STORED)
            player.giveOrDrop(item)
            return item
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
        if (!local(at)) return null
        if (!releasing.add(token)) return null
        return try {
            // The synchronous Storage API executes each stage inline.
            runCatching { restore(token, at, DIRECT, DIRECT, null).getNow(null) }
                .onFailure { plugin.logger.warning("Cannot release $token: ${it.message}") }
                .getOrNull()
        } finally {
            releasing.remove(token)
        }
    }

    private fun restore(
        token: UUID,
        at: Location,
        database: Executor,
        region: Executor,
        use: SaddleUse?,
    ): CompletableFuture<Animal?> {
        val table = services.storedAnimals() ?: return CompletableFuture.completedFuture(null)
        return CompletableFuture
            .supplyAsync({ table.get(token) }, database)
            .thenApplyAsync({ entry ->
                if (entry != null &&
                    (use == null || use.held() != null)
                ) {
                    prepare(entry, at)
                } else {
                    null
                }
            }, region)
            .thenApplyAsync({ attempt ->
                attempt?.takeIf { it.existing || claims.reserve(table, token, it.key) }
            }, database)
            .thenComposeAsync({ attempt ->
                if (attempt == null || (!attempt.existing && !claims.start(token))) {
                    return@thenComposeAsync CompletableFuture.completedFuture(null)
                }
                val finish = materialize(table, token, attempt, at, use?.reserve() ?: true)
                CompletableFuture.supplyAsync(finish, database)
            }, region)
    }

    private fun prepare(
        entry: StoredAnimal,
        at: Location,
    ): Attempt? {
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
                return Attempt(body, pending, pending)
            }
            // Legacy claims also survive a crash between spawning and confirmation.
            plugin.logger.warning("Cannot verify release of ${entry.token} ($pending); retaining snapshot")
            return null
        }
        val body = load(entry.data, at)
        val attempt = "${body.uniqueId}:${at.world.uid}:${at.chunk.x}:${at.chunk.z}$SPAWNING"
        return Attempt(body, pending, attempt)
    }

    // Only the returned database operation runs off the region thread.
    private fun materialize(
        table: StoredAnimals,
        token: UUID,
        attempt: Attempt,
        at: Location,
        valid: Boolean,
    ): () -> Animal? {
        val body = attempt.body
        if (attempt.existing) {
            if (!valid || !plugin.server.isOwnedByCurrentRegion(body)) return { null }
        } else if (!valid || !canRestore(body, at) || !spawn(body, at)) {
            return {
                table.claim(token, attempt.key, null)
                null
            }
        }
        val animal = services.animals().get(body) ?: return { null }
        return { animal.takeIf { table.confirm(token, attempt.key) } }
    }

    private fun canRestore(
        body: Entity,
        at: Location,
    ): Boolean {
        val policies = services.profiles() ?: return true
        // The core can read the stored PDC before the body is added to the world.
        val animal = services.animals().get(body) ?: return false
        if (services.companions()?.managed(animal.id) == true) return false
        val profile = animal.profile
        return profile.allows("storage") && policies.permits(profile, ProfileAction.SPAWN, at) &&
            policies.permits(profile, ProfileAction.ENTER, at)
    }

    @EventHandler
    public fun used(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.hand != EquipmentSlot.HAND) return
        if (event.useItemInHand() == org.bukkit.event.Event.Result.DENY) return
        val item = event.item ?: return
        val id = token(item) ?: return
        event.isCancelled = true
        val block = event.clickedBlock ?: return
        val face = event.blockFace
        val at = block.location.add(face.modX + HALF, face.modY.toDouble(), face.modZ + HALF)
        if (!local(at)) return
        if (!releasing.add(id)) return
        val use = SaddleUse(event.player, at, id)
        val region = Executor { schedule(at, it::run) }

        restore(id, at, Executor { runAsync(it::run) }, region, use)
            .whenCompleteAsync({ animal, failure ->
                try {
                    if (failure != null) plugin.logger.warning("Cannot release $id: ${failure.message}")
                    if (animal == null) use.refund()
                } finally {
                    releasing.remove(id)
                }
            }, region)
    }

    private inner class SaddleUse(
        val player: Player,
        val at: Location,
        val id: UUID,
    ) {
        private var reserved: ItemStack? = null

        fun held(): ItemStack? {
            if (id !in releasing || !plugin.server.isOwnedByCurrentRegion(player)) return null
            if (!player.isOnline || player.world != at.world) return null
            return player.inventory.itemInMainHand.takeIf { token(it) == id }
        }

        fun reserve(): Boolean {
            val stack = held() ?: return false
            reserved = stack.clone().apply { amount = 1 }
            player.inventory.setItemInMainHand(if (stack.amount == 1) null else stack.subtract())
            return true
        }

        fun refund() {
            val item = reserved ?: return
            if (plugin.server.isOwnedByCurrentRegion(player) && player.isOnline) {
                player.giveOrDrop(item)
            } else {
                at.world.dropItem(at, item)
            }
        }
    }
}

private fun Player.giveOrDrop(item: ItemStack) {
    inventory.addItem(item).values.forEach { world.dropItem(location, it) }
}

// Only claims whose region task has not begun can safely be undone on shutdown.
private class ReleaseClaims {
    private val waiting = ConcurrentHashMap<UUID, () -> Boolean>()
    private var closed = false

    @Synchronized
    fun reserve(
        table: StoredAnimals,
        token: UUID,
        key: String,
    ): Boolean {
        if (closed || !table.claim(token, null, key)) return false
        waiting[token] = { table.claim(token, key, null) }
        return true
    }

    fun start(token: UUID): Boolean = waiting.remove(token) != null

    @Synchronized
    fun close(warn: (String) -> Unit) {
        closed = true
        waiting.keys.forEach { token ->
            val undo = waiting.remove(token) ?: return@forEach
            if (!runCatching(undo).getOrDefault(false)) warn("Could not clear unstarted release of $token")
        }
    }
}

private fun local(at: Location): Boolean =
    Bukkit.isOwnedByCurrentRegion(at.world, at.blockX shr CHUNK_SHIFT, at.blockZ shr CHUNK_SHIFT)

private class Attempt(
    val body: Entity,
    val previous: String?,
    val key: String,
) {
    val existing get() = previous == key
}

private val DIRECT = Executor { it.run() }
private const val HALF = 0.5
private const val CHUNK_SHIFT = 4
private const val SPAWNING = ":spawning"
