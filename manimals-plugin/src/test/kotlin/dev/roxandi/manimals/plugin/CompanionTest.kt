package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.AnimalProfileChanged
import dev.roxandi.manimals.api.AnimalRecallEvent
import dev.roxandi.manimals.api.AnimalSpawnRequest
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.CompanionOutcome
import dev.roxandi.manimals.api.CompanionRead
import dev.roxandi.manimals.api.CompanionResult
import dev.roxandi.manimals.api.CompanionStatus
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnershipChanged
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.CompanionBodies
import dev.roxandi.manimals.core.animal.GoalController
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.time.ServerGameClock
import dev.roxandi.manimals.modules.BuiltinModules
import dev.roxandi.manimals.modules.ownership.OwnershipModule
import dev.roxandi.manimals.modules.products.ProductsModule
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.Item
import org.bukkit.entity.Mob
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.permissions.Permission
import org.bukkit.permissions.PermissionDefault
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.CatMock
import java.util.UUID
import java.util.concurrent.CompletionStage

@Tag("MA-S03")
class CompanionTest {
    private val server =
        MockBukkit.mock(
            object : ServerMock() {
                override fun isOwnedByCurrentRegion(entity: Entity) = true

                override fun isOwnedByCurrentRegion(
                    world: World,
                    chunkX: Int,
                    chunkZ: Int,
                ) = true
            },
        )
    private val plugin = MockBukkit.createMockPlugin("MAnimals")
    private val world = FarmWorld(server).also(server::addWorld)
    private val player = server.addPlayer()
    private val other = server.addPlayer()
    private val cat = NamespacedId.of("cat")
    private val codec = IndividualCodec()
    private val images = mutableListOf<Individual>()
    private var failSave = false
    private lateinit var core: MAnimalsCore
    private val pets get() = checkNotNull(core.companions())
    private val binder get() = core.animals() as AnimalBinder
    private val changes = mutableListOf<UUID>()
    private var veto = false
    private var requests = 0

    private fun body() =
        object : CatMock(server, UUID.randomUUID()) {
            override fun getWidth() = 0.6

            override fun getHeight() = 0.8

            override fun isLeashed() = false

            override fun setRemoveWhenFarAway(remove: Boolean) = Unit
        }

    @BeforeEach
    fun start() {
        server.pluginManager.addPermission(Permission("manimals.animals", PermissionDefault.TRUE))
        world.loadChunk(0, 0)
        player.teleport(Location(world, 8.5, 100.0, 8.5))
        other.teleport(player.location)
        world.getBlockAt(8, 99, 10).type = Material.STONE
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun change(event: OwnershipChanged) {
                    changes += event.id
                }

                @EventHandler
                fun recall(event: AnimalRecallEvent) {
                    if (veto) event.isCancelled = true
                }

                @EventHandler
                fun spawn(event: AnimalSpawnRequest) {
                    requests++
                }
            },
            plugin,
        )
        enable()
    }

    private fun enable() {
        core = MAnimalsCore(plugin, goals = GoalController { _, _ -> }, effects = NoEffects)
        core.companionBodies =
            object : CompanionBodies {
                override fun create(
                    at: Location,
                    type: Class<out Entity>,
                ): Mob = body().apply { location = at }

                override fun save(body: Mob): ByteArray {
                    check(!failSave)
                    images += checkNotNull(codec.read(body.persistentDataContainer))
                    return byteArrayOf(images.lastIndex.toByte())
                }

                override fun load(
                    data: ByteArray,
                    at: Location,
                ): Mob =
                    body().apply {
                        location = at
                        codec.write(persistentDataContainer, images[data.single().toInt()])
                    }

                override fun place(
                    body: Mob,
                    at: Location,
                ): Boolean {
                    val entity = body as CatMock
                    entity.location = at
                    server.registerEntity(entity)
                    return true
                }
            }
        core.onLoad(
            BuiltinModules.modules(core, plugin.dataFolder.toPath()) + tamingModule(plugin, core) +
                OwnershipModule(core, plugin) + petModule(plugin, core) + storageModule(plugin, core),
        )
        core.onEnable()
        if (core.ownerIndex() != null) drain()
    }

    @AfterEach
    fun stop() {
        core.onDisable()
        MockBukkit.unmock()
    }

    private fun drain() {
        checkNotNull(core.ownerIndex()).of(player.uniqueId)
        checkNotNull(MockBukkit.getMock()).scheduler.performOneTick()
    }

    private fun <T> CompletionStage<T>.await(): T {
        val result = toCompletableFuture()
        repeat(10) {
            if (result.isDone) return result.join()
            drain()
        }
        error("companion request did not complete")
    }

    private fun grant(key: String) = pets.grant(player, cat, "companion", key).await()

    private fun collection() = (pets.getOwned(player.uniqueId).await() as CompanionRead.Ready).entries

    @Test
    fun `promotion commits variant and owner before profile observer unloads`() {
        plugin.dataFolder.resolve("profiles").mkdirs()
        plugin.dataFolder.resolve("profiles/stray.yml").writeText(
            "lifecycle: ephemeral\ncapabilities: {behavior: true}\npolicies: {adoption: allow}",
        )
        assertFalse(core.reload().failed)
        val source = body().apply { location = player.location }
        val id = UUID.randomUUID()
        val raw =
            Individual(
                id,
                cat,
                null,
                3,
                emptyMap(),
                variant = "patch",
                profile = checkNotNull(core.profiles().resolve("stray", cat)),
            )
        codec.write(source.persistentDataContainer, raw)
        server.registerEntity(source)
        binder.bind(source)
        val calls = mutableListOf<UUID>()
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun profile(event: AnimalProfileChanged) {
                    calls += event.id
                    binder.release(source)
                }
            },
            plugin,
        )
        assertEquals(CompanionOutcome.OK, pets.adopt(player, id, "companion").await().outcome)
        assertEquals(listOf(id), calls)
        assertNull(binder.loaded(id))
        assertEquals(CompanionStatus.UNLOADED, collection().single().status)
        assertEquals(CompanionOutcome.UNLOADED, pets.activate(player, id).await().outcome)
        binder.bind(source)
        val restored = checkNotNull(binder.loaded(id))
        assertEquals("patch", restored.variant)
        assertEquals(player.uniqueId, core.taming()?.owner(restored))
        assertEquals(listOf(id), changes)
        assertEquals(0, requests)
    }

    @Test
    fun `only the original body binds on restart and grants survive transfer`() {
        val id = grant("shop").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val live = checkNotNull(binder.loaded(id))
        val original = checkNotNull(core.control().body(live))
        checkNotNull(core.taming()).addTrust(live, 13.0, "test")
        val trust = checkNotNull(core.taming()).trust(live)
        core.onDisable()
        enable()
        binder.bind(original)
        val stale = body().apply { location = player.location }
        codec.write(stale.persistentDataContainer, checkNotNull(codec.read(original.persistentDataContainer)))
        server.registerEntity(stale)
        binder.release(original)
        binder.bind(stale)
        assertNull(binder.loaded(id))
        assertNull(binder.get(stale))
        binder.bind(original)
        assertEquals(CompanionOutcome.BUSY, pets.activate(player, id).await().outcome)
        assertEquals(CompanionOutcome.OK, pets.transfer(player, id, other).await().outcome)
        assertEquals(id, grant("shop").id)
        assertTrue(collection().isEmpty())
        assertEquals(CompanionOutcome.OK, pets.dismiss(other, id).await().outcome)
        assertEquals(CompanionOutcome.OK, pets.activate(other, id).await().outcome)
        val restored = checkNotNull(binder.loaded(id))
        assertEquals(trust, checkNotNull(core.taming()).trust(restored))
        assertEquals(other.uniqueId, core.taming()?.owner(restored))
        assertEquals(1, requests)
        assertEquals(listOf(id, id), changes)
    }

    @Test
    fun `quick rejoin invalidates departure while a completed departure restores once`() {
        val id = grant("ticket").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val original = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        assertTrue(player.disconnect())
        assertTrue(player.reconnect())
        repeat(4) { drain() }
        assertEquals(CompanionStatus.ACTIVE, collection().single().status)
        assertEquals(original, core.control().body(checkNotNull(binder.loaded(id))))
        assertTrue(player.disconnect())
        repeat(4) { drain() }
        assertNull(binder.loaded(id))
        assertTrue(player.reconnect())
        player.teleport(Location(world, 8.5, 100.0, 8.5))
        assertEquals(CompanionStatus.DISMISSED, collection().single().status)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        assertEquals(listOf(id), changes)
        assertEquals(1, requests)
    }

    @Test
    fun `death without recovery removes the owner session entry`() {
        val file = plugin.dataFolder.resolve("profiles/companion.yml")
        file.parentFile.mkdirs()
        file.writeText(
            "capabilities: {behavior: true, taming: true, ownership: true, pet: true}\n" +
                "policies: {max-active-per-owner: 1, summon: same-world-safe}",
        )
        assertFalse(core.reload().failed)
        val id = grant("sold").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        binder.forget(checkNotNull(core.control().body(checkNotNull(binder.loaded(id)))))
        assertEquals(CompanionStatus.DECEASED, collection().single().status)
        assertTrue(checkNotNull(core.ownership()).owned(player.uniqueId).isEmpty())
    }

    @Test
    fun `shop retry and simultaneous activations reserve one slot across restart`() {
        val first = grant("one")
        val second = grant("two")
        assertEquals(CompanionOutcome.OK, first.outcome)
        assertEquals(CompanionOutcome.REPLAYED, grant("one").outcome)
        assertEquals(listOf(first.id, second.id), changes)
        assertEquals(2, collection().size)
        val attempts = listOf(first, first, second).map { pets.activate(player, it.id) }.map { it.await() }
        assertEquals(1, attempts.count { it.outcome == CompanionOutcome.OK })
        assertEquals(1, requests)
        val live = checkNotNull(binder.loaded(first.id))
        assertEquals(player.uniqueId, core.taming()?.owner(live))
        assertFalse(checkNotNull(core.taming()).transfer(live, player.uniqueId, other.uniqueId))
        assertNull(core.storage()?.store(live, player))
        val body = checkNotNull(core.control().body(live))
        binder.release(body)
        assertEquals(CompanionOutcome.UNLOADED, pets.activate(player, first.id).await().outcome)
        binder.bind(body)
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, first.id).await().outcome)
        assertNull(binder.loaded(first.id))
        core.onDisable()
        enable()
        assertEquals(first.id, grant("one").id)
        assertEquals(CompanionOutcome.OK, pets.activate(player, first.id).await().outcome)
        assertEquals(1, requests)
        assertEquals(CompanionOutcome.ACTIVE_LIMIT, pets.activate(player, second.id).await().outcome)
        assertEquals(CompanionOutcome.OK, pets.transfer(player, first.id, other).await().outcome)
        assertEquals(other.uniqueId, core.taming()?.owner(checkNotNull(binder.loaded(first.id))))
        assertEquals(CompanionOutcome.DENIED, pets.dismiss(player, first.id).await().outcome)
        assertEquals(listOf(first.id, second.id, first.id), changes)
    }

    @Test
    @Tag("MA-S05")
    fun `failed save veto and stale permission keep the original checkpoint`() {
        val id = grant("ticket").id
        veto = true
        assertEquals(CompanionOutcome.CANCELLED, pets.activate(player, id).await().outcome)
        veto = false
        val activation = pets.activate(player, id)
        val deny = player.addAttachment(plugin, "manimals.animals", false)
        assertFalse(activation.await().outcome == CompanionOutcome.OK)
        player.removeAttachment(deny)
        assertNull(binder.loaded(id))
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        failSave = true
        assertEquals(CompanionOutcome.UNAVAILABLE, pets.dismiss(player, id).await().outcome)
        assertEquals(CompanionStatus.ACTIVE, collection().single().status)
        assertTrue(checkNotNull(core.control().body(checkNotNull(binder.loaded(id)))).isValid)
    }

    private fun producer(): UUID {
        val root = plugin.dataFolder
        root.resolve("profiles").mkdirs()
        root.resolve("profiles/farm.yml").writeText(
            "capabilities: {behavior: true, taming: true, ownership: true, pet: true, needs: true, " +
                "simulation: true, products: true}\n" +
                "policies: {max-active-per-owner: 1, summon: same-world-safe}",
        )
        root.resolve("species").mkdirs()
        root.resolve("species/producer.yml").writeText(
            """
            body: {type: CAT, movement: ground}
            products:
              milk: {item: minecraft:milk_bucket, tool: minecraft:bucket, cooldown: 5s, consume_tool: true}
              egg: {item: minecraft:egg, every: 1s}
            """.trimIndent(),
        )
        assertFalse(core.reload().failed)
        val species = NamespacedId.of("producer")
        val id = pets.grant(player, species, "farm", "milk").await().id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        player.inventory.setItemInMainHand(ItemStack(Material.BUCKET))
        return id
    }

    private fun collect(id: UUID) {
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
    }

    @Test
    fun `late dismissal veto keeps the scheduled product from skipped ticks exactly once`() {
        val id = producer()
        val live = checkNotNull(binder.loaded(id))
        val egg = checkNotNull(core.species().get(live.species)).products.getValue("egg")
        val control = core.control()

        fun eggs() =
            world.entities
                .filterIsInstance<Item>()
                .map { it.itemStack }
                .filter { it.type == Material.EGG }
                .sumOf { it.amount }

        (core.clock as ServerGameClock).advance(20)
        assertEquals(0, eggs())
        var checks = 0
        core.profiles().restrict { _, action, _ ->
            if (action == ProfileAction.CHANGE && ++checks == 2) {
                collect(id)
                control.produce(live, egg, emptyMap(), player)
                false
            } else {
                true
            }
        }
        assertEquals(CompanionOutcome.STALE, pets.dismiss(player, id).await().outcome)
        assertEquals(1, eggs())
        assertFalse(player.inventory.contains(Material.EGG))
        assertEquals(Material.BUCKET, player.inventory.itemInMainHand.type)
        control.save(live)
        assertEquals(1, eggs())
    }

    @Test
    fun `second CHANGE callback cannot collect from a checkpointed companion or dismiss it twice`() {
        val id = producer()
        var checks = 0
        var nested: CompletionStage<CompanionResult>? = null
        core.profiles().restrict { _, action, _ ->
            if (action == ProfileAction.CHANGE && ++checks == 2) {
                nested = pets.dismiss(player, id)
                collect(id)
            }
            true
        }
        val pending = pets.dismiss(player, id)
        assertEquals(CompanionOutcome.BUSY, checkNotNull(nested).await().outcome)
        assertFalse(player.inventory.contains(Material.MILK_BUCKET))
        assertEquals(Material.BUCKET, player.inventory.itemInMainHand.type)
        assertEquals(CompanionOutcome.OK, pending.await().outcome)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        collect(id)
        assertTrue(player.inventory.contains(Material.MILK_BUCKET))
    }

    @Test
    fun `denial and snapshot failure release the dismissal guard`() {
        val id = producer()
        val live = checkNotNull(binder.loaded(id))
        var checks = 0
        val veto = core.profiles().restrict { _, action, _ -> action != ProfileAction.CHANGE || ++checks != 2 }
        veto.use { assertEquals(CompanionOutcome.STALE, pets.dismiss(player, id).await().outcome) }
        assertTrue(core.control().allows(live, "products"))
        failSave = true
        assertEquals(CompanionOutcome.UNAVAILABLE, pets.dismiss(player, id).await().outcome)
        failSave = false
        collect(id)
        assertTrue(player.inventory.contains(Material.MILK_BUCKET))
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, id).await().outcome)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        player.inventory.setItemInMainHand(ItemStack(Material.BUCKET))
        collect(id)
        assertEquals(Material.BUCKET, player.inventory.itemInMainHand.type)
    }

    @Test
    fun `collecting while dismissal waits for SQL cannot duplicate a product on restore`() {
        val id = producer()
        val species = NamespacedId.of("producer")
        val pending = pets.dismiss(player, id)
        collect(id)
        assertFalse(player.inventory.contains(Material.MILK_BUCKET))
        assertEquals(Material.BUCKET, player.inventory.itemInMainHand.type)
        val products = core.modules().get(NamespacedId.of("products")) as ProductsModule
        val milk = checkNotNull(core.species().get(species)).products.getValue("milk")
        assertFalse(core.control().allows(checkNotNull(binder.loaded(id)), "manimals:products"))
        assertNull(products.act(checkNotNull(binder.loaded(id)), milk))
        assertEquals(CompanionOutcome.OK, pending.await().outcome)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        collect(id)
        assertTrue(player.inventory.contains(Material.MILK_BUCKET))
        assertNull(products.act(checkNotNull(binder.loaded(id)), milk))
    }

    @Test
    fun `transfer cannot overwrite a trust change from the last assignment restriction`() {
        val id = grant("trust").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val taming = checkNotNull(core.taming())
        val live = checkNotNull(binder.loaded(id))
        val trust = taming.trust(live)
        var entered = false
        var changed = false
        core.profiles().restrict { _, action, _ ->
            if (entered && action == ProfileAction.CHANGE && !changed) {
                changed = true
                taming.addTrust(live, 7.0, "test")
            }
            if (action == ProfileAction.ENTER) entered = true
            true
        }
        val transfer = pets.transfer(player, id, other).await()
        assertTrue(changed)
        assertEquals(trust + 7.0, taming.trust(live))
        assertEquals(CompanionOutcome.STALE, transfer.outcome)
        assertEquals(player.uniqueId, taming.owner(live))
        assertEquals(listOf(id), changes)
        assertEquals(CompanionOutcome.OK, pets.transfer(player, id, other).await().outcome)
        assertEquals(trust + 7.0, taming.trust(checkNotNull(binder.loaded(id))))
    }

    @Test
    fun `legacy transfer cannot spend a same owner promotion at the recipient limit`() {
        other.addAttachment(plugin, "manimals.limit.0", true)
        val ownership = checkNotNull(core.ownership())
        assertEquals(0, ownership.limit(other))
        val source = body().apply { location = player.location }
        val id = UUID.randomUUID()
        codec.write(source.persistentDataContainer, Individual(id, cat, null, 2, emptyMap()))
        server.registerEntity(source)
        binder.bind(source)
        val live = checkNotNull(binder.loaded(id))
        val taming = checkNotNull(core.taming())
        assertTrue(taming.tame(live, player.uniqueId, "feeding"))
        var promotion: CompletionStage<CompanionResult>? = null
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun promote(event: AnimalTameEvent) {
                    if (event.method == "transfer") promotion = pets.adopt(player, id, "companion")
                }
            },
            plugin,
        )
        assertFalse(taming.transfer(live, player.uniqueId, other.uniqueId))
        assertTrue(pets.managed(id))
        assertFalse(pets.reserved(other.uniqueId, id))
        assertFalse(pets.reserved(player.uniqueId, id))
        assertEquals(CompanionOutcome.OK, checkNotNull(promotion).await().outcome)
        assertEquals(player.uniqueId, taming.owner(checkNotNull(binder.loaded(id))))
        assertTrue(ownership.owned(other.uniqueId).isEmpty())
    }

    @Test
    fun `database startup failure freezes a companion bond until a healthy restart`() {
        val id = grant("outage").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val live = checkNotNull(binder.loaded(id))
        val original = checkNotNull(core.control().body(live))
        core.onDisable()
        val config = plugin.dataFolder.resolve("config.yml")
        plugin.dataFolder.resolve("blocked").writeText("file")
        config.writeText("db: {file: blocked/unreachable.db}")
        enable()
        assertNull(core.ownerIndex())
        binder.bind(original)
        assertNull(binder.loaded(id))
        assertNull(binder.get(original))
        assertFalse(checkNotNull(core.taming()).abandon(live))
        assertFalse(checkNotNull(core.taming()).transfer(live, player.uniqueId, other.uniqueId))
        val legacy = body().apply { location = player.location }
        val ordinary = Individual(UUID.randomUUID(), cat, null, 2, emptyMap())
        codec.write(legacy.persistentDataContainer, ordinary)
        server.registerEntity(legacy)
        binder.bind(legacy)
        assertEquals(ordinary.id, binder.loaded(ordinary.id)?.id)
        core.onDisable()
        config.delete()
        enable()
        binder.bind(original)
        assertEquals(player.uniqueId, core.taming()?.owner(checkNotNull(binder.loaded(id))))
        assertEquals(CompanionOutcome.BUSY, pets.activate(player, id).await().outcome)
    }
}
