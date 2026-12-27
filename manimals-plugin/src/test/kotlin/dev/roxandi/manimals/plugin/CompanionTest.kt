package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.AnimalInteractionEvent
import dev.roxandi.manimals.api.AnimalMaterialized
import dev.roxandi.manimals.api.AnimalMemory
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalProfileChanged
import dev.roxandi.manimals.api.AnimalRecallEvent
import dev.roxandi.manimals.api.AnimalSpawnFailed
import dev.roxandi.manimals.api.AnimalSpawnRequest
import dev.roxandi.manimals.api.AnimalSpawned
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.CharacterIdentity
import dev.roxandi.manimals.api.CompanionOutcome
import dev.roxandi.manimals.api.CompanionRead
import dev.roxandi.manimals.api.CompanionResult
import dev.roxandi.manimals.api.CompanionStatus
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.OwnershipChanged
import dev.roxandi.manimals.api.OwnershipLifecycle
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.SpawnFailure
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTracker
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
import dev.roxandi.manimals.modules.storage.StorageModule
import dev.roxandi.manimals.testkit.FakeModelBackend
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Cat
import org.bukkit.entity.Entity
import org.bukkit.entity.Item
import org.bukkit.entity.Mob
import org.bukkit.entity.Pig
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.permissions.Permission
import org.bukkit.permissions.PermissionDefault
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.CatMock
import org.mockbukkit.mockbukkit.entity.EntityMock
import org.mockbukkit.mockbukkit.entity.PigMock
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletionStage

private fun File.strayMarket(world: World) {
    resolve("species").mkdirs()
    resolve("species/cat.yml").writeText(
        """
        name: Market cat
        body: {type: CAT, movement: ground}
        behavior: {extends: [house_cat]}
        taming: [feeding]
        breeds: {alley: {name: Alley, variants: {patch: {weight: 1}}}}
        """.trimIndent(),
    )
    resolve("profiles").mkdirs()
    resolve("profiles/stray.yml").writeText(
        "lifecycle: ephemeral\ncapabilities: {behavior: true}\npolicies: {adoption: allow}",
    )
    resolve("populations").mkdirs()
    resolve("populations/market.yml").writeText(
        """
        profile: stray
        species: manimals:cat
        breeds: {alley: 1}
        habitat:
          world: ${world.name}
          anchors: {stall: {x: 24, y: 100, z: 8}}
          surfaces: [STONE]
        population:
          target-per-area: 1
          max-per-area: 1
          max-per-world: 1
          group-size: 1..1
          activation-radius: 48
          deactivation-radius: 80
          respawn-delay: 2t
        """.trimIndent(),
    )
    world.loadChunk(1, 0)
    for (x in 22..26) for (z in 6..10) world.getBlockAt(x, 99, z).type = Material.STONE
}

@Tag("MA-S03")
internal abstract class CompanionFixture : CompanionBodies {
    protected val server =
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
    protected var preventRemoval = false
    protected val codec = IndividualCodec()
    private val images = mutableListOf<Individual>()
    private val helmets = mutableListOf<ItemStack?>()
    private val saddles = mutableListOf<Boolean>()
    protected var failSave = false
    protected var onPlacement: () -> Unit = {}
    protected val pigeon = NamespacedId.of("pigeon")

    protected fun carrier(id: UUID = UUID.randomUUID()) =
        object : PigMock(server, id) {
            override fun canUseEquipmentSlot(slot: EquipmentSlot) = slot == EquipmentSlot.HEAD

            override fun getWidth() = 0.6

            override fun getHeight() = 0.8

            override fun isLeashed() = false

            override fun setRemoveWhenFarAway(remove: Boolean) = Unit

            override fun setVisibleByDefault(visible: Boolean) = Unit

            override fun remove() {
                if (!preventRemoval) super.remove()
            }
        }

    protected fun body() =
        object : CatMock(server, UUID.randomUUID()) {
            override fun canUseEquipmentSlot(slot: EquipmentSlot) = slot == EquipmentSlot.HEAD

            private var tether: Entity? = null

            override fun getWidth() = 0.6

            override fun getHeight() = 0.8

            override fun isLeashed() = tether != null

            override fun getLeashHolder(): Entity = checkNotNull(tether)

            override fun setLeashHolder(holder: Entity?): Boolean {
                tether = holder
                return true
            }

            override fun setRemoveWhenFarAway(remove: Boolean) = Unit
        }

    override fun create(
        at: Location,
        type: Class<out Entity>,
    ): Mob =
        if (type == Pig::class.java) {
            carrier().apply { location = at }
        } else {
            body().apply { location = at }
        }

    override fun save(body: Mob): ByteArray {
        check(!failSave)
        images += checkNotNull(codec.read(body.persistentDataContainer))
        helmets += body.equipment.helmet?.clone()
        saddles += (body as? Pig)?.hasSaddle() == true
        return byteArrayOf(images.lastIndex.toByte())
    }

    override fun load(
        data: ByteArray,
        at: Location,
    ): Mob {
        val index = data.single().toInt()
        val image = images[index]
        val copy = create(at, if (image.species == pigeon) Pig::class.java else Cat::class.java)
        if (image.species == pigeon) {
            val flag = NamespacedKey("manimals", "carrier")
            copy.persistentDataContainer.set(flag, PersistentDataType.BOOLEAN, true)
        }
        codec.write(copy.persistentDataContainer, image)
        copy.equipment.helmet = helmets[index]?.clone()
        if (copy is Pig) copy.setSaddle(saddles[index])
        return copy
    }

    override fun place(
        body: Mob,
        at: Location,
    ): Boolean {
        val entity = body as EntityMock
        entity.location = at
        server.registerEntity(entity)
        onPlacement()
        return true
    }

    protected val plugin = MockBukkit.createMockPlugin("MAnimals")
    protected val world = FarmWorld(server).also(server::addWorld)
    protected val player = server.addPlayer()
    protected val other = server.addPlayer()
    protected val cat = NamespacedId.of("cat")
    protected lateinit var core: MAnimalsCore
    protected val pets get() = checkNotNull(core.companions())
    protected val binder get() = core.animals() as AnimalBinder
    protected val changes = mutableListOf<UUID>()
    protected var veto = false
    protected var requests = 0
    protected val spawned = mutableListOf<UUID>()
    protected val failures = mutableListOf<SpawnFailure>()
    protected var onRecall: () -> Unit = {}
    protected var onSpawn: () -> Unit = {}
    protected var onFailure: (UUID) -> Unit = {}
    protected val pack = UUID(1, 2)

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
                    onRecall()
                    if (veto) event.isCancelled = true
                }

                @EventHandler
                fun spawn(event: AnimalSpawnRequest) {
                    requests++
                    onSpawn()
                }

                @EventHandler
                fun success(event: AnimalSpawned) {
                    spawned += event.spawn.id
                }

                @EventHandler
                fun failure(event: AnimalSpawnFailed) {
                    failures += event.reason
                    onFailure(event.spawn.id)
                }
            },
            plugin,
        )
        startCore()
    }

    protected open fun startCore() = enable()

    protected fun enable(
        bonds: Boolean = true,
        extra: (MAnimalsCore) -> List<AnimalModule> = { emptyList() },
    ) {
        core = MAnimalsCore(plugin, goals = GoalController { _, _ -> }, effects = NoEffects)
        core.companionBodies = this
        val modules = BuiltinModules.modules(core, plugin.dataFolder.toPath())
        val gameplay =
            if (bonds) {
                listOf(tamingModule(plugin, core)) + rpModules(plugin, core) + OwnershipModule(core, plugin) +
                    storageModule(plugin, core) + petModule(plugin, core)
            } else {
                rpModules(plugin, core)
            }
        core.onLoad(modules + gameplay + extra(core))
        core.onEnable()
        if (core.ownerIndex() != null) drain()
    }

    @AfterEach
    fun stop() {
        core.onDisable()
        MockBukkit.unmock()
    }

    protected fun drain() {
        checkNotNull(core.ownerIndex()).of(player.uniqueId)
        checkNotNull(MockBukkit.getMock()).scheduler.performOneTick()
    }

    protected fun <T> CompletionStage<T>.await(): T {
        val result = toCompletableFuture()
        repeat(10) {
            if (result.isDone) return result.join()
            drain()
        }
        error("companion request did not complete")
    }

    protected fun grant(key: String) = pets.grant(player, cat, "companion", key).await()

    protected fun collection() = (pets.getOwned(player.uniqueId).await() as CompanionRead.Ready).entries

    protected fun observation() = (core.ownership()?.ownedState(player.uniqueId) as OwnerRead.Ready).list.single()
}

internal class CompanionInteractionTest : CompanionFixture() {
    @Test
    fun `travel recall is opt in local and vetoable`() {
        val id = grant("travel").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        val initial = body.location
        val from = player.location
        world.getBlockAt(12, 99, 10).type = Material.STONE
        player.teleport(Location(world, 12.5, 100.0, 8.5))
        drain()
        assertEquals(initial, body.location)
        plugin.dataFolder.resolve("config.yml").writeText("whistle: {on_travel: true}")
        assertFalse(core.reload().failed)
        var calls = 0
        onRecall = { calls++ }
        veto = true
        PlayerTeleportEvent(player, from, player.location).callEvent()
        drain()
        assertEquals(1, calls)
        assertEquals(initial, body.location)
        veto = false
        PlayerTeleportEvent(player, from, player.location).callEvent()
        drain()
        assertEquals(2, calls)
        assertEquals(12.5, body.location.x)
        PlayerTeleportEvent(player, from, player.location).callEvent()
        drain()
        assertEquals(2, calls)
    }
}

internal class CompanionGestureTest : CompanionFixture() {
    override fun startCore() {
        val files = plugin.dataFolder.resolve("modules").apply { mkdirs() }
        files.resolve("rp-memory.yaml").writeText("enabled: true")
        files.resolve("rp-interactions.yaml").writeText(
            """
            enabled: true
            rp:
              interactions:
                - profile: companion
                  gesture: sneak
                  item: minecraft:salmon
                  permission: cat.pet
                  action: pet
                  cooldown_ticks: 50
                - {profile: companion, gesture: click, item: minecraft:salmon, action: feed}
                - {profile: companion, gesture: click, item: minecraft:brush, action: brush, zone: neck}
                - {profile: companion, gesture: sneak, item: minecraft:lead, action: leash, permission: cat.leash}
            """.trimIndent(),
        )
        enable()
    }

    @Test
    fun `RP leash attachment allows native empty hand removal before dismissal`() {
        val id = grant("detach").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val cat = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        player.addAttachment(plugin, "cat.leash", true)
        player.inventory.setItemInMainHand(ItemStack(Material.LEAD, 2))
        player.isSneaking = true
        assertFalse(PlayerInteractEntityEvent(player, cat).callEvent())
        player.isSneaking = false
        assertEquals(player, cat.leashHolder)
        assertEquals(1, player.inventory.itemInMainHand.amount)
        assertEquals(CompanionOutcome.DENIED, pets.dismiss(player, id).await().outcome)
        player.inventory.setItemInMainHand(ItemStack(Material.AIR))
        val veto = PlayerInteractEntityEvent(player, cat)
        veto.isCancelled = true
        assertFalse(veto.callEvent())
        core.profiles().restrict { _, action, _ -> action != ProfileAction.CHANGE }.use {
            assertFalse(PlayerInteractEntityEvent(player, cat).callEvent())
        }
        assertFalse(PlayerInteractEntityEvent(player, cat, EquipmentSlot.OFF_HAND).callEvent())
        assertTrue(PlayerInteractEntityEvent(player, cat).callEvent())
        assertEquals(player, cat.leashHolder)
        // MockBukkit does not run Paper's native interaction after the event.
        assertTrue(cat.setLeashHolder(null))
        assertFalse(PlayerInteractEntityEvent(player, cat).callEvent())
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, id).await().outcome)
        assertEquals(CompanionStatus.DISMISSED, collection().single().status)
    }

    @Test
    fun `empty hand removal requires a current owner who still holds the lead`() {
        val id = grant("holder").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val cat = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        assertFalse(PlayerInteractEntityEvent(player, cat).callEvent())
        assertTrue(cat.setLeashHolder(other))
        assertFalse(PlayerInteractEntityEvent(player, cat).callEvent())
        assertFalse(PlayerInteractEntityEvent(other, cat).callEvent())
        assertTrue(cat.setLeashHolder(player))
        val deny = player.addAttachment(plugin, "manimals.animals", false)
        assertFalse(PlayerInteractEntityEvent(player, cat).callEvent())
        player.removeAttachment(deny)
        val restriction =
            core.profiles().restrict { _, action, _ ->
                if (action == ProfileAction.CHANGE) cat.setLeashHolder(null)
                true
            }
        restriction.use { assertFalse(PlayerInteractEntityEvent(player, cat).callEvent()) }
        assertFalse(cat.isLeashed)
    }

    @Test
    fun `a sneak leash route blocks native lead clicks even with permission`() {
        val id = grant("leash").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        var attempts = 0
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalInteractionEvent) {
                    attempts++
                    event.isCancelled = true
                }
            },
            plugin,
        )
        player.inventory.setItemInMainHand(ItemStack(Material.LEAD))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        player.isSneaking = true
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertEquals(0, attempts)
        player.addAttachment(plugin, "cat.leash", true)
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertEquals(1, attempts)
        player.isSneaking = false
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertEquals(1, attempts)
        assertEquals(1, player.inventory.itemInMainHand.amount)
    }

    @Test
    fun `recheck permission item and actor after a veto callback before spending the cooldown`() {
        val id = grant("veto").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val live = checkNotNull(binder.loaded(id))
        val body = checkNotNull(core.control().body(live))
        val inventory = player.inventory
        val access = player.addAttachment(plugin)
        player.isSneaking = true
        inventory.setItemInMainHand(ItemStack(Material.SALMON, 2))
        access.setPermission("cat.pet", true)
        var veto: (AnimalInteractionEvent) -> Unit = { it.isCancelled = true }
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalInteractionEvent) = veto(event)
            },
            plugin,
        )

        fun click() = assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        click()
        veto = { access.setPermission("cat.pet", false) }
        click()
        access.setPermission("cat.pet", true)
        veto = { inventory.setItemInMainHand(ItemStack(Material.BRUSH)) }
        click()
        player.isSneaking = false
        veto = { error("missing hit zone") }
        click()
        assertEquals(10.0, core.taming()?.trust(live))
        inventory.setItemInMainHand(ItemStack(Material.SALMON, 2))
        veto = {}
        click()
        assertEquals(1, inventory.itemInMainHand.amount)
        assertEquals(12.0, core.taming()?.trust(live))
        val memory = core.modules().get(NamespacedId.of("rp-memory")) as AnimalMemory
        assertEquals(0.05, memory.attitude(live, player.uniqueId))
    }

    @Test
    fun `an explicit main hand route owns the food click even when denied or cooling down`() {
        val id = grant("hands").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val live = checkNotNull(binder.loaded(id))
        val body = checkNotNull(core.control().body(live))
        val taming = checkNotNull(core.taming())
        val inventory = player.inventory
        inventory.setItemInMainHand(ItemStack(Material.SALMON, 3))
        inventory.setItemInOffHand(ItemStack(Material.BRUSH))
        player.isSneaking = true
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertEquals(3, inventory.itemInMainHand.amount)
        player.addAttachment(plugin, "cat.pet", true)
        assertFalse(PlayerInteractEntityEvent(player, body, EquipmentSlot.OFF_HAND).callEvent())
        assertEquals(10.0, taming.trust(live))
        repeat(2) { assertFalse(PlayerInteractEntityEvent(player, body).callEvent()) }
        assertEquals(11.0, taming.trust(live))
        assertEquals(3, inventory.itemInMainHand.amount)
        player.isSneaking = false
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertEquals(3, inventory.itemInMainHand.amount)
        assertEquals(Material.BRUSH, inventory.itemInOffHand.type)
    }
}

internal class CompanionHomeTest : CompanionFixture() {
    @Test
    fun `starter home is private safe and survives only same owner restoration`() {
        val id = grant("home").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val live = checkNotNull(binder.loaded(id))
        val homes = checkNotNull(core.homes())
        val pet = checkNotNull(core.pet())
        assertFalse("home" in pet.available(live, player.uniqueId))
        val body = checkNotNull(core.control().body(live))
        player.teleport(body.location)
        assertFalse(homes.set(id, other))
        assertTrue(homes.set(id, player))
        assertTrue("home" in pet.available(live, player.uniqueId))
        assertEquals(CompanionStatus.AT_HOME, collection().single().status)
        assertEquals(CompanionOutcome.ACTIVE_LIMIT, pets.activate(player, grant("second").id).await().outcome)
        assertNull(homes.destination(id, other.uniqueId))
        assertFalse(homes.clear(id, other))
        val original = checkNotNull(homes.destination(id, player.uniqueId))
        player.teleport(Location(world, 9.5, 100.0, 10.5))
        val floor = world.getBlockAt(9, 99, 10)
        floor.type = Material.STONE
        assertTrue(homes.set(id, player))
        assertEquals(CompanionStatus.ACTIVE, collection().first { it.id == id }.status)
        val adjacent = checkNotNull(homes.destination(id, player.uniqueId))
        assertEquals(original.x + 1, adjacent.x)
        floor.type = Material.AIR
        assertNull(homes.destination(id, player.uniqueId))
        assertFalse(pet.command(live, player.uniqueId, "home"))
        floor.type = Material.STONE
        core.profiles().restrict { _, action, at -> action != ProfileAction.ENTER || at.blockX != 9 }.use {
            assertNull(homes.destination(id, player.uniqueId))
            assertFalse(homes.set(id, player))
        }
        assertTrue(pet.command(live, player.uniqueId, "home"))
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, id).await().outcome)
        assertNull(homes.destination(id, player.uniqueId))
        assertFalse(homes.clear(id, player))
        player.teleport(Location(world, 8.5, 100.0, 8.5))
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        assertEquals(adjacent, homes.destination(id, player.uniqueId))
        assertTrue(homes.clear(id, player))
        assertNull(homes.destination(id, player.uniqueId))
        world.getBlockAt(8, 99, 8).type = Material.STONE
        assertTrue(homes.set(id, player))
        assertEquals(CompanionOutcome.OK, pets.transfer(player, id, other).await().outcome)
        assertNull(homes.destination(id, other.uniqueId))
        assertEquals(CompanionOutcome.OK, pets.transfer(other, id, player).await().outcome)
        assertNull(homes.destination(id, player.uniqueId))
    }

    @Test
    fun `a restriction revoking permission cannot commit a home or expose a destination`() {
        val id = grant("revoked").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val homes = checkNotNull(core.homes())
        player.teleport(Location(world, 8.5, 100.0, 10.5))
        assertTrue(homes.set(id, player))
        val permissions = player.addAttachment(plugin)
        core.profiles().restrict { _, _, _ ->
            permissions.setPermission("manimals.animals", false)
            true
        }
        assertFalse(homes.set(id, player))
        permissions.setPermission("manimals.animals", true)
        assertNull(homes.destination(id, player.uniqueId))
        permissions.setPermission("manimals.animals", true)
        assertFalse(homes.clear(id, player))
    }
}

internal class CarrierCompanionTest : CompanionFixture() {
    private fun confirm(status: Status) = PlayerResourcePackStatusEvent(player, pack, status).callEvent()

    private fun grantBird(): UUID {
        plugin.dataFolder.resolve("config.yml").writeText("model_readiness: { pack_id: '$pack' }")
        assertFalse(core.reload().failed)
        val models = FakeModelBackend()
        core.models =
            object : ModelBackend by models {
                override fun hasModel(model: NamespacedId) = true

                override fun spawnTracker(
                    entity: Entity,
                    model: NamespacedId,
                ): ModelTracker? = models.spawnTracker(entity, NamespacedId.of("test_bird"))
            }

        PlayerResourcePackStatusEvent(other, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        confirm(Status.DECLINED)
        val grant = pets.grant(player, pigeon, "companion", "bird").await()
        assertEquals(CompanionOutcome.OK, grant.outcome)
        return grant.id
    }

    @Test
    fun `a confirmed bystander cannot replace a carrier owner who becomes a spectator during placement`() {
        val id = grantBird()
        confirm(Status.SUCCESSFULLY_LOADED)
        onPlacement = { player.gameMode = org.bukkit.GameMode.SPECTATOR }
        assertEquals(CompanionOutcome.CANCELLED, pets.activate(player, id).await().outcome)
        assertEquals(OwnerStatus.STORED, observation().status)
        assertTrue(spawned.isEmpty())
        assertNull(binder.loaded(id))
    }

    @Test
    fun `only owner pack confirmation admits a purchased or dismissed carrier`() {
        val id = grantBird()
        assertEquals(CompanionOutcome.UNAVAILABLE, pets.activate(player, id).await().outcome)
        assertEquals(0, requests)
        assertNull(binder.loaded(id))
        confirm(Status.SUCCESSFULLY_LOADED)
        onPlacement = { confirm(Status.DECLINED) }
        assertEquals(CompanionOutcome.CANCELLED, pets.activate(player, id).await().outcome)
        assertNull(binder.loaded(id))
        assertTrue(world.entities.none { it is Pig && it.isValid })
        assertEquals(CompanionStatus.DISMISSED, collection().single().status)
        assertEquals(OwnerStatus.STORED, observation().status)
        onPlacement = {}
        PlayerResourcePackStatusEvent(other, pack, Status.DECLINED).callEvent()
        confirm(Status.SUCCESSFULLY_LOADED)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, id).await().outcome)
        assertEquals(OwnerStatus.STORED, observation().status)
        PlayerResourcePackStatusEvent(other, pack, Status.SUCCESSFULLY_LOADED).callEvent()
        confirm(Status.DECLINED)
        assertEquals(CompanionOutcome.UNAVAILABLE, pets.activate(player, id).await().outcome)
        assertEquals(CompanionStatus.DISMISSED, collection().single().status)
        confirm(Status.SUCCESSFULLY_LOADED)
        PlayerResourcePackStatusEvent(other, pack, Status.DECLINED).callEvent()
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        assertEquals(2, requests)
        assertEquals(listOf(SpawnFailure.CANCELLED), failures)
        assertEquals(listOf(id), spawned)
    }

    @Test
    fun `an unconfirmed carrier removal keeps the reservation and ownership observation`() {
        val id = grantBird()
        confirm(Status.SUCCESSFULLY_LOADED)
        onPlacement = { confirm(Status.DECLINED) }
        preventRemoval = true
        assertEquals(CompanionOutcome.UNCERTAIN, pets.activate(player, id).await().outcome)
        assertEquals(CompanionStatus.PENDING, collection().single().status)
        assertEquals(OwnerStatus.UNLOADED, observation().status)
        confirm(Status.SUCCESSFULLY_LOADED)
        assertEquals(CompanionOutcome.UNCERTAIN, pets.activate(player, id).await().outcome)
        assertEquals(1, requests)
    }

    @Test
    fun `a newer ownership observation supersedes carrier rollback`() {
        val id = grantBird()
        confirm(Status.SUCCESSFULLY_LOADED)
        onPlacement = { confirm(Status.DECLINED) }
        onFailure = { (core.ownership() as OwnershipLifecycle).detached(it, OwnerStatus.UNKNOWN) }
        assertEquals(CompanionOutcome.CANCELLED, pets.activate(player, id).await().outcome)
        assertEquals(CompanionStatus.DISMISSED, collection().single().status)
        assertEquals(OwnerStatus.UNKNOWN, observation().status)
    }

    @Test
    fun `a changed indexed owner prevents a stale carrier rollback`() {
        val id = grantBird()
        val newer = observation().entry.copy(owner = other.uniqueId)
        confirm(Status.SUCCESSFULLY_LOADED)
        onPlacement = { confirm(Status.DECLINED) }
        onFailure = { core.ownerIndex()?.put(newer) }
        assertEquals(CompanionOutcome.UNCERTAIN, pets.activate(player, id).await().outcome)
        assertEquals(newer, core.ownerIndex()?.get(id))
        assertEquals(CompanionStatus.PENDING, collection().single().status)
        assertEquals(OwnerStatus.UNLOADED, observation().status)
    }

    @Test
    fun `pack loss in recall or spawn callbacks prevents placement and permits retry`() {
        val id = grantBird()
        val before = observation()
        onRecall = { confirm(Status.DECLINED) }
        confirm(Status.SUCCESSFULLY_LOADED)
        assertEquals(CompanionOutcome.STALE, pets.activate(player, id).await().outcome)
        assertEquals(0, requests)
        onRecall = {}
        onSpawn = { confirm(Status.DECLINED) }
        confirm(Status.SUCCESSFULLY_LOADED)
        assertEquals(CompanionOutcome.CANCELLED, pets.activate(player, id).await().outcome)
        assertEquals(listOf(SpawnFailure.STALE), failures)
        assertEquals(CompanionStatus.DISMISSED, collection().single().status)
        assertEquals(before, observation())
        assertNull(binder.loaded(id))
        assertTrue(world.entities.none { it is Pig && it.isValid })
        onSpawn = {}
        confirm(Status.SUCCESSFULLY_LOADED)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        assertEquals(2, requests)
        assertEquals(listOf(id), spawned)
    }

    @Test
    fun `a vanished materializing carrier reserves its slot and only its original body can return`() {
        val id = grantBird()
        confirm(Status.SUCCESSFULLY_LOADED)
        var removed: Entity? = null
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun materialize(event: AnimalMaterialized) {
                    if (event.id == id && removed == null) {
                        removed = checkNotNull(server.getEntity(event.bodyId)).also { it.remove() }
                    }
                }
            },
            plugin,
        )
        assertEquals(CompanionOutcome.UNCERTAIN, pets.activate(player, id).await().outcome)
        assertNull(binder.loaded(id))
        assertEquals(CompanionStatus.PENDING, collection().single().status)
        assertEquals(OwnerStatus.UNLOADED, observation().status)
        assertEquals(CompanionOutcome.UNCERTAIN, pets.activate(player, id).await().outcome)
        assertEquals(CompanionOutcome.ACTIVE_LIMIT, pets.activate(player, grant("second").id).await().outcome)
        assertEquals(listOf(SpawnFailure.ERROR), failures)
        val missing = checkNotNull(removed)
        core.onDisable()
        enable()
        assertEquals(CompanionOutcome.UNCERTAIN, pets.activate(player, id).await().outcome)

        fun rebind(bodyId: UUID) =
            carrier(bodyId).also {
                it.location = missing.location
                missing.persistentDataContainer.copyTo(it.persistentDataContainer, true)
                server.registerEntity(it)
                binder.bind(it)
            }
        rebind(UUID.randomUUID())
        assertNull(binder.loaded(id))
        val original = rebind(missing.uniqueId)
        assertEquals(original, core.control().body(checkNotNull(binder.loaded(id))))
        assertEquals(1, requests)
        assertTrue(spawned.isEmpty())
    }

    @Test
    fun `a separate saddle flag changed during dismissal keeps the live body`() {
        val id = grantBird()
        confirm(Status.SUCCESSFULLY_LOADED)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val pig = core.control().body(checkNotNull(binder.loaded(id))) as Pig
        val request = pets.dismiss(player, id)
        pig.setSaddle(true)
        assertEquals(CompanionOutcome.STALE, request.await().outcome)
        assertTrue(pig.isValid && pig.hasSaddle())
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, id).await().outcome)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        assertTrue((core.control().body(checkNotNull(binder.loaded(id))) as Pig).hasSaddle())
    }

    @Test
    fun `death recovery needs the owner pack and restores the carrier without a second spawn`() {
        val id = grantBird()
        confirm(Status.SUCCESSFULLY_LOADED)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val first = checkNotNull(binder.loaded(id))
        val body = checkNotNull(core.control().body(first))
        confirm(Status.DECLINED)
        binder.forget(body)
        body.remove()
        assertEquals(CompanionStatus.RECOVERING, collection().single().status)
        assertEquals(CompanionOutcome.COOLDOWN, pets.activate(player, id).await().outcome)
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
        scheduler.performTicks(checkNotNull(first.profile.recoveryTicks).toLong())
        assertEquals(CompanionOutcome.UNAVAILABLE, pets.activate(player, id).await().outcome)
        assertNull(binder.loaded(id))
        assertEquals(OwnerStatus.STORED, observation().status)
        PlayerResourcePackStatusEvent(other, pack, Status.DECLINED).callEvent()
        confirm(Status.SUCCESSFULLY_LOADED)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val recovered = checkNotNull(binder.loaded(id))
        assertEquals(first.variant, recovered.variant)
        assertEquals(player.uniqueId, core.taming()?.owner(recovered))
        assertEquals(OwnerStatus.ACTIVE, observation().status)
        assertEquals(1, requests)
        assertEquals(listOf(id), spawned)
        assertTrue(failures.isEmpty())
    }
}

internal class CompanionPersistenceTest : CompanionFixture() {
    @Test
    fun `transfer rollback keeps an immediately rebound source and its next transfer commits`() {
        val id = grant("rebind").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        val pending = pets.transfer(player, id, other)
        binder.release(body)
        binder.bind(body)
        assertEquals(id, binder.loaded(id)?.id)
        assertEquals(CompanionOutcome.STALE, pending.await().outcome)
        assertEquals(player.uniqueId, core.ownerIndex()?.get(id)?.owner)
        assertEquals(CompanionOutcome.OK, pets.transfer(player, id, other).await().outcome)
        binder.release(body)
        binder.bind(body)
        assertEquals(other.uniqueId, core.taming()?.owner(checkNotNull(binder.loaded(id))))
    }

    @Test
    fun `death of rebound transfer source recovers only for the committed owner`() {
        val id = grant("terminal").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        val pending = pets.transfer(player, id, other)
        binder.release(body)
        binder.bind(body)
        binder.forget(body)
        assertEquals(CompanionOutcome.STALE, pending.await().outcome)
        assertEquals(CompanionStatus.RECOVERING, collection().single().status)
        assertEquals(player.uniqueId, core.ownerIndex()?.get(id)?.owner)
        assertEquals(CompanionOutcome.DENIED, pets.activate(other, id).await().outcome)
    }

    @Test
    fun `a replacement identity on the placed body is quarantined without deleting it`() {
        val id = grant("changed").id
        val replacement = Individual(UUID.randomUUID(), cat, null, 2, emptyMap())
        onPlacement = {
            val placed = world.entities.filterIsInstance<Cat>().single()
            codec.write(placed.persistentDataContainer, replacement)
        }
        assertEquals(CompanionOutcome.UNCERTAIN, pets.activate(player, id).await().outcome)
        assertEquals(CompanionStatus.PENDING, collection().single().status)
        val survivor = world.entities.filterIsInstance<Cat>().single()
        assertTrue(survivor.isValid)
        assertEquals(replacement.id, binder.get(survivor)?.id)
        assertTrue(spawned.isEmpty())
    }

    @ParameterizedTest
    @ValueSource(strings = ["body", "actor", "permission", "landing", "selection", "policy", "reconnect"])
    fun `native placement rechecks the owner and actual destination before success`(change: String) {
        var identity = CharacterIdentity(UUID.randomUUID(), UUID.randomUUID())
        checkNotNull(core.identities()).register { identity }
        val id = grant("guard").id
        val origin = player.location
        val permission = player.addAttachment(plugin)
        val floor = world.getBlockAt(8, 99, 10)
        var allowed = true
        core.profiles().restrict { _, action, _ -> action != ProfileAction.ENTER || allowed }
        onPlacement = {
            when (change) {
                "body" -> {
                    world.entities
                        .filterIsInstance<Cat>()
                        .single()
                        .teleport(origin)
                }

                "actor" -> {
                    player.teleport(origin.clone().add(1.0, 0.0, 0.0))
                }

                "reconnect" -> {
                    check(player.disconnect() && player.reconnect())
                    player.teleport(origin)
                }

                "permission" -> {
                    permission.setPermission("manimals.animals", false)
                }

                "landing" -> {
                    floor.type = Material.AIR
                }

                "selection" -> {
                    identity = identity.copy(session = UUID.randomUUID())
                }

                "policy" -> {
                    allowed = false
                }
            }
        }
        assertEquals(CompanionOutcome.CANCELLED, pets.activate(player, id).await().outcome)
        assertTrue(spawned.isEmpty())
        assertNull(binder.loaded(id))
        assertTrue(world.entities.none { it is Cat && it.isValid })
        assertEquals(OwnerStatus.STORED, observation().status)
        assertEquals(CompanionStatus.DISMISSED, collection().single().status)
        player.teleport(origin)
        player.removeAttachment(permission)
        floor.type = Material.STONE
        allowed = true
        onPlacement = {}
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        assertEquals(listOf(id), spawned)
    }

    @Test
    fun `dismissal snapshots native gear independently and refuses changed equipment`() {
        val id = grant("helmet").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val body = core.control().body(checkNotNull(binder.loaded(id))) as Mob
        val helmet = ItemStack(Material.IRON_HELMET)
        body.equipment.helmet = helmet
        val pending = pets.dismiss(player, id)
        body.equipment.helmet = null
        assertEquals(CompanionOutcome.STALE, pending.await().outcome)
        assertTrue(body.isValid)
        assertEquals(CompanionStatus.ACTIVE, collection().single().status)
        body.equipment.helmet = helmet
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, id).await().outcome)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val restored = core.control().body(checkNotNull(binder.loaded(id))) as Mob
        assertEquals(helmet, restored.equipment.helmet)
    }
}

internal class CompanionDataTest : CompanionFixture() {
    @ParameterizedTest
    @ValueSource(strings = ["taming", "ownership", "pet", "absent"])
    fun `disabled gameplay preserves cargo until confirmed death and honors recovery after restart`(off: String) {
        val modules = plugin.dataFolder.resolve("modules").apply { mkdirs() }
        modules.resolve("rp-memory.yaml").writeText("enabled: true")
        modules.resolve("rp-interactions.yaml").writeText("enabled: true")
        val profile = plugin.dataFolder.resolve("profiles/companion.yml")
        profile.parentFile.mkdirs()
        profile.writeText(
            "capabilities: {behavior: true, taming: true, ownership: true, pet: true, " +
                "rp-memory: true, rp-interactions: true, bags: true}\n" +
                "policies: {damage: normal, max-active-per-owner: 1, summon: same-world-safe, recovery-ticks: 1200}",
        )
        core.onDisable()
        enable()
        val id = grant("restart").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val live = checkNotNull(binder.loaded(id))
        val body = core.control().body(live) as Mob

        @Suppress("UNCHECKED_CAST")
        val bags = core.registries.moduleData.get(NamespacedId.of("bags")) as ModuleDataCodec<Map<Int, ItemStack>>
        val cargo = ItemStack(Material.WHEAT, 3)
        assertTrue(core.control().writeData(live, bags, mapOf(1 to cargo)))
        core.onDisable()
        val switch = modules.resolve("$off.yaml")
        if (off != "absent") switch.writeText("enabled: false")
        enable(bonds = off != "absent")
        BuiltinModules.protectDisabled(core, plugin)
        assertNull(core.pet())
        if (off != "pet") assertNull(core.ownership())
        if (off == "taming") assertNull(core.taming())
        binder.bind(body)
        assertEquals(id, binder.loaded(id)?.id)
        val source = DamageSource.builder(DamageType.GENERIC).build()
        EntityDeathEvent(body, source, mutableListOf()).apply { isCancelled = true }.callEvent()
        assertEquals(mapOf(1 to cargo), core.control().readData(live, bags))
        assertTrue(world.entities.filterIsInstance<Item>().isEmpty())
        assertEquals(player.uniqueId, core.ownerIndex()?.get(id)?.owner)
        binder.release(body)
        repeat(2) { EntityDeathEvent(body, source, mutableListOf()).callEvent() }
        assertEquals(
            cargo,
            world.entities
                .filterIsInstance<Item>()
                .single()
                .itemStack,
        )
        assertNull(codec.read(body.persistentDataContainer))
        body.remove()
        drain()
        assertEquals(player.uniqueId, core.ownerIndex()?.get(id)?.owner)
        core.onDisable()
        switch.delete()
        enable()
        assertEquals(CompanionStatus.RECOVERING, collection().single().status)
        assertEquals(CompanionOutcome.COOLDOWN, pets.activate(player, id).await().outcome)
        checkNotNull(MockBukkit.getMock()).scheduler.performTicks(1200)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val restored = checkNotNull(binder.loaded(id))
        assertEquals(player.uniqueId, core.taming()?.owner(restored))
        assertTrue(core.control().readData(restored, bags).isNullOrEmpty())
    }
}

internal class CompanionTest : CompanionFixture() {
    @Test
    fun `a stray keeps its slot until adoption commits and never retires during reservation`() {
        plugin.dataFolder.strayMarket(world)
        val report = core.reload()
        assertFalse(report.failed, report.diagnostics.toString())
        val area = core.populations()
        val request = area.spawnPopulation("market").await()
        val id = checkNotNull(request.id) { request.toString() }
        val stray = checkNotNull(binder.loaded(id))
        assertEquals("patch", stray.variant)
        val source = checkNotNull(core.control().body(stray))
        other.teleport(source.location.add(150.0, 0.0, 0.0))
        player.teleport(source.location)
        val homes = checkNotNull(core.homes())
        assertFalse(homes.set(id, player))
        val cancelled = pets.adopt(player, id, "companion")
        assertTrue(pets.managed(id))
        assertFalse(homes.set(id, player))
        player.teleport(other.location)
        checkNotNull(MockBukkit.getMock()).scheduler.performOneTick()
        assertEquals(0, area.metrics().pending)
        assertEquals(CompanionOutcome.STALE, cancelled.await().outcome)
        assertFalse(pets.managed(id))
        assertEquals(1, area.inspect("market")?.worldOccupied)
        drain()
        assertEquals(1, area.metrics().pending)
        player.teleport(source.location)
        assertEquals(CompanionOutcome.OK, pets.adopt(player, id, "companion").await().outcome)
        assertEquals(0, area.inspect("market")?.worldOccupied)
        assertEquals(id, binder.get(source)?.id)
        assertTrue(homes.set(id, player))
        val market = checkNotNull(homes.destination(id, player.uniqueId))
        assertEquals(CompanionStatus.AT_HOME, collection().single().status)
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, id).await().outcome)
        player.teleport(Location(world, 8.5, 100.0, 8.5))
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        assertEquals("patch", checkNotNull(binder.loaded(id)).variant)
        assertEquals(market, homes.destination(id, player.uniqueId))
        assertEquals(CompanionStatus.ACTIVE, collection().single().status)
    }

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
    @Tag("R-TAME-07")
    fun `a hungry companion cannot lose its bond on the final skipped day at shutdown`() {
        plugin.dataFolder.resolve("config.yml").writeText("taming: {trust: {flee_chance: 1}}")
        val profile = plugin.dataFolder.resolve("profiles/companion.yml")
        profile.parentFile.mkdirs()
        profile.writeText(
            """
            capabilities: {behavior: true, simulation: true, needs: true, taming: true, ownership: true, pet: true}
            policies: {max-active-per-owner: 1, summon: same-world-safe}
            """.trimIndent(),
        )
        assertFalse(core.reload().failed)
        val id = grant("hungry").id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        val animal = checkNotNull(binder.loaded(id))
        val original = checkNotNull(core.control().body(animal))
        core.control().setNeeds(animal, mapOf(NamespacedId.of("hunger") to 0.0))
        checkNotNull(core.taming()).addTrust(animal, -100.0, "test")
        (core.clock as ServerGameClock).advance(24_000)
        core.onDisable()
        enable()
        binder.bind(original)
        val restored = checkNotNull(binder.loaded(id))
        assertEquals(player.uniqueId, core.taming()?.owner(restored))
        assertEquals(original, core.control().body(restored))
        assertEquals(CompanionStatus.ACTIVE, collection().single().status)
        assertEquals(CompanionOutcome.ACTIVE_LIMIT, pets.activate(player, grant("another").id).await().outcome)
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
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        player.teleport(body.location)
        val homes = checkNotNull(core.homes())
        assertTrue(homes.set(id, player))
        binder.forget(body)
        assertNull(homes.destination(id, player.uniqueId))
        assertFalse(homes.set(id, player))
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

    private fun configureProducer(): NamespacedId {
        val root = plugin.dataFolder
        root.resolve("profiles").mkdirs()
        root.resolve("profiles/farm.yml").writeText(
            "capabilities: {behavior: true, taming: true, ownership: true, pet: true, needs: true, " +
                "simulation: true, products: true}\n" +
                "policies: {max-active-per-owner: 1, summon: same-world-safe, recovery-ticks: 5}",
        )
        root.resolve("species").mkdirs()
        root.resolve("species/producer.yml").writeText(
            """
            body: {type: CAT, movement: ground}
            taming: [feeding]
            products:
              milk: {item: minecraft:milk_bucket, tool: minecraft:bucket, cooldown: 5s, consume_tool: true}
              egg: {item: minecraft:egg, every: 1s}
            """.trimIndent(),
        )
        assertFalse(core.reload().failed)
        player.inventory.setItemInMainHand(ItemStack(Material.BUCKET))
        return NamespacedId.of("producer")
    }

    private fun producer(): UUID {
        val id = pets.grant(player, configureProducer(), "farm", "milk").await().id
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        return id
    }

    private fun collect(id: UUID) {
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
    }

    private fun eggs() =
        world.entities
            .filterIsInstance<Item>()
            .map { it.itemStack }
            .filter { it.type == Material.EGG }
            .sumOf { it.amount }

    @Test
    @Tag("R-SIM-05")
    fun `rejected placement pays no timer products and retry catches up once`() {
        val id = producer()
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, id).await().outcome)
        (core.clock as ServerGameClock).advance(20)
        val floor = world.getBlockAt(8, 99, 10)
        onPlacement = {
            binder.bind(world.entities.filterIsInstance<Cat>().single { it.isValid })
            collect(id)
            floor.type = Material.AIR
        }
        assertEquals(CompanionOutcome.CANCELLED, pets.activate(player, id).await().outcome)
        assertEquals(Material.BUCKET, player.inventory.itemInMainHand.type)
        assertEquals(0, eggs())
        onPlacement = {}
        floor.type = Material.STONE
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        assertEquals(1, eggs())
        core.control().save(checkNotNull(binder.loaded(id)))
        assertEquals(1, eggs())
    }

    @Test
    @Tag("R-PRD-03")
    fun `saddle storage blocks milking until the saved producer is released`() {
        val id = UUID.randomUUID()
        val source = body().apply { location = player.location }
        codec.write(source.persistentDataContainer, Individual(id, configureProducer(), null, 2, emptyMap()))
        server.registerEntity(source)
        binder.bind(source)
        val live = checkNotNull(binder.loaded(id))
        assertTrue(checkNotNull(core.taming()).tame(live, player.uniqueId, "feeding"))
        val database = ArrayDeque<() -> Unit>()
        val storage =
            StorageModule(
                core,
                plugin,
                save = { save(it as Mob) },
                load = ::load,
                spawn = { entity, at -> place(entity as Mob, at) },
                runAsync = database::addLast,
            )
        core.isStoring = storage.isStoring
        var stored = false
        storage.storeAsync(live, player, { binder.loaded(id)?.copy(loadedTicks = 0) }) { stored = it }
        collect(id)
        assertFalse(player.inventory.contains(Material.MILK_BUCKET))
        assertEquals(Material.BUCKET, player.inventory.itemInMainHand.type)
        database.removeFirst()()
        assertTrue(stored)
        binder.release(source)
        val saddle =
            player.inventory
                .all(Material.SADDLE)
                .values
                .single()
        assertEquals(id, storage.release(saddle, player.location)?.id)
        collect(id)
        assertTrue(player.inventory.contains(Material.MILK_BUCKET))
        player.inventory.setItemInMainHand(ItemStack(Material.BUCKET))
        collect(id)
        assertEquals(Material.BUCKET, player.inventory.itemInMainHand.type)
    }

    @Test
    @Tag("R-PRD-03")
    fun `recovery preserves a milking cooldown spent since the last checkpoint`() {
        val id = producer()
        val body = core.control().body(checkNotNull(binder.loaded(id))) as Mob
        collect(id)
        assertTrue(player.inventory.contains(Material.MILK_BUCKET))
        player.inventory.remove(Material.MILK_BUCKET)
        player.inventory.setItemInMainHand(ItemStack(Material.BUCKET))
        val clock = core.clock as ServerGameClock
        clock.advance(20)
        EntityDeathEvent(body, DamageSource.builder(DamageType.GENERIC).build(), mutableListOf()).callEvent()
        assertEquals(0, eggs())
        body.remove()
        drain()
        assertEquals(CompanionStatus.RECOVERING, collection().single().status)
        clock.advance(5)
        assertEquals(CompanionOutcome.OK, pets.activate(player, id).await().outcome)
        collect(id)
        assertFalse(player.inventory.contains(Material.MILK_BUCKET))
        assertEquals(Material.BUCKET, player.inventory.itemInMainHand.type)
        clock.advance(100)
        core.control().save(checkNotNull(binder.loaded(id)))
        collect(id)
        assertTrue(player.inventory.contains(Material.MILK_BUCKET))
    }

    @Test
    fun `late dismissal veto keeps the scheduled product from skipped ticks exactly once`() {
        val id = producer()
        val live = checkNotNull(binder.loaded(id))
        val egg = checkNotNull(core.species().get(live.species)).products.getValue("egg")
        val control = core.control()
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
