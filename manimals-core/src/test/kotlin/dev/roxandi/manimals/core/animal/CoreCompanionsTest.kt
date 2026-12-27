package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalRecallEvent
import dev.roxandi.manimals.api.AnimalSpawnRequest
import dev.roxandi.manimals.api.AnimalSpawned
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.CharacterIdentity
import dev.roxandi.manimals.api.CompanionOutcome
import dev.roxandi.manimals.api.CompanionOwnership
import dev.roxandi.manimals.api.CompanionRead
import dev.roxandi.manimals.api.CompanionSection
import dev.roxandi.manimals.api.CompanionStatus
import dev.roxandi.manimals.api.HomeAnchor
import dev.roxandi.manimals.api.Homes
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerRecord
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.OwnershipLifecycle
import dev.roxandi.manimals.api.Pet
import dev.roxandi.manimals.api.PetCommandExecution
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.behavior.CommandTicket
import dev.roxandi.manimals.core.command.MaCommands
import dev.roxandi.manimals.core.db.Database
import dev.roxandi.manimals.core.db.SqlCompanions
import dev.roxandi.manimals.core.db.indexedOwner
import io.mockk.mockk
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.permissions.Permission
import org.bukkit.permissions.PermissionDefault
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Vector
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.CatMock
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private class OwnerCodec(
    name: String,
) : CompanionSection<UUID> {
    override val id = NamespacedId.of(name)
    override val version = 1
    private val key = NamespacedKey("test", "owner")

    override fun encode(
        value: UUID,
        into: PersistentDataContainer,
    ) = into.set(key, PersistentDataType.STRING, value.toString())

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ): UUID = UUID.fromString(from.get(key, PersistentDataType.STRING))

    override fun assign(
        value: UUID?,
        previous: UUID?,
        owner: UUID,
        trust: Double,
        tick: Long,
    ) = owner.takeIf { previous == value }
}

private class Bonds(
    val core: MAnimalsCore,
) : AnimalModule,
    Taming by mockk(relaxed = true) {
    override val id = NamespacedId.of("taming")
    val codec = OwnerCodec("taming")

    override fun onLoad(registries: Registries) {
        registries.moduleData.register(codec)
    }

    override fun owner(animal: Animal) = core.control().readData(animal, codec)
}

private class Owners(
    val core: MAnimalsCore,
) : AnimalModule,
    CompanionOwnership,
    OwnershipLifecycle,
    Homes,
    Ownership by mockk(relaxed = true) {
    var home: HomeAnchor? = null
    var recalls = 0

    override fun destination(
        animal: UUID,
        actor: UUID,
    ) = home?.takeIf { it.animal == animal && it.owner == actor }

    override fun set(
        animal: UUID,
        player: Player,
        region: String?,
    ) = error("not used")

    override fun clear(
        animal: UUID,
        player: Player,
    ) = error("not used")

    override val id = NamespacedId.of("ownership")
    var safe = true
    var maximum = 3
    var available = true
    var answer = RecallResult.RECALLED
    val entries = mutableMapOf<UUID, OwnerRecord>()

    override fun onLoad(registries: Registries) {
        registries.moduleData.register(OwnerCodec("ownership"))
    }

    override fun limit(player: Player) = maximum

    override fun can(
        animal: Animal,
        player: UUID,
        right: String,
    ) = entries[animal.id]?.entry?.owner == player

    override fun ownedState(player: UUID): OwnerRead =
        if (available) OwnerRead.Ready(entries.values.filter { it.entry.owner == player }) else OwnerRead.Unavailable

    override fun getOwned(player: UUID) = CompletableFuture.completedStage(ownedState(player))

    override fun inactive(entry: OwnedAnimal) {
        entries[entry.id] = OwnerRecord(entry, OwnerStatus.STORED, 1)
    }

    override fun landing(
        player: Player,
        body: Mob,
        animal: Animal,
    ) = player.location.takeIf { safe }

    override fun recall(
        animal: UUID,
        player: Player,
        done: (RecallResult) -> Unit,
    ) {
        recalls++
        done(answer)
    }

    override fun bound(animal: Animal) {
        val owner = core.taming()?.owner(animal) ?: return
        val entry = OwnedAnimal(animal.id, owner, animal.species, null, null, 0.0, 0.0, 0.0, 1)
        core.ownerIndex()?.position(entry)
        entries[entry.id] = OwnerRecord(entry, OwnerStatus.ACTIVE, (entries[entry.id]?.revision ?: 0) + 1)
    }

    override fun detached(
        animal: UUID,
        status: OwnerStatus,
    ) {
        entries.computeIfPresent(animal) { _, row -> row.copy(status = status, revision = row.revision + 1) }
    }
}

private class PetBodies(
    val mock: ServerMock,
) : CompanionBodies {
    private val codec = IndividualCodec()
    private val images = mutableListOf<Individual>()
    var place = true
    var fail = false

    fun cat(at: Location) =
        object : CatMock(mock, UUID.randomUUID()) {
            init {
                location = at
            }

            override fun isLeashed() = false

            override fun canUseEquipmentSlot(slot: org.bukkit.inventory.EquipmentSlot) = true

            override fun setRemoveWhenFarAway(remove: Boolean) = Unit
        }

    override fun create(
        at: Location,
        type: Class<out Entity>,
    ): Mob = cat(at)

    override fun save(body: Mob): ByteArray {
        check(!fail)
        images += checkNotNull(codec.read(body.persistentDataContainer))
        return byteArrayOf(images.lastIndex.toByte())
    }

    override fun load(
        data: ByteArray,
        at: Location,
    ): Mob = cat(at).apply { codec.write(persistentDataContainer, images[data.single().toInt()]) }

    override fun place(
        body: Mob,
        at: Location,
    ): Boolean {
        if (place) mock.registerEntity(body as CatMock)
        return place
    }
}

@Tag("MA-S05")
class CoreCompanionsTest {
    private val mock =
        MockBukkit.mock(
            object : ServerMock() {
                override fun isOwnedByCurrentRegion(entity: Entity) = true
            },
        )
    private val plugin = MockBukkit.createMockPlugin("MAnimals")
    private val world = mock.addSimpleWorld("town")
    private val player = mock.addPlayer()
    private val other = mock.addPlayer()
    private var core = MAnimalsCore(plugin, goals = GoalController { _, _ -> })
    private var owners = Owners(core)
    private val bodies = PetBodies(mock)
    private val binder get() = core.animals() as AnimalBinder
    private val pets get() = checkNotNull(core.companions())
    private val cat = NamespacedId.of("cat")
    private val commands = MaCommands(core, mock)
    private var spawn = true
    private var tame = true
    private var recall: () -> Unit = {}
    private var spawned: () -> Unit = {}
    private var ticket = CommandTicket()

    @BeforeEach
    fun start() {
        val folder = plugin.dataFolder
        folder.resolve("species").mkdirs()
        folder.resolve("species/cat.yml").writeText("body: {type: CAT, movement: ground}")
        folder.resolve("profiles").mkdirs()
        folder.resolve("profiles/companion.yml").writeText(
            "capabilities: {behavior: true, taming: true, ownership: true, pet: true}\n" +
                "policies: {max-active-per-owner: 1, departure: dismiss, recovery-ticks: 25, summon: same-world-safe}",
        )
        folder.resolve("profiles/street.yml").writeText(
            "lifecycle: ephemeral\ncapabilities: {}\npolicies: {adoption: allow}",
        )
        mock.pluginManager.addPermission(Permission("manimals.animals", PermissionDefault.TRUE))
        player.teleport(world.spawnLocation)
        other.teleport(player.location)
        enable()
    }

    private fun enable() {
        core.companionBodies = bodies
        core.onLoad(
            listOf(
                Bonds(core),
                owners,
                object : AnimalModule, Pet by mockk(relaxed = true) {
                    override val id = NamespacedId.of("pet")

                    override fun submit(
                        animal: Animal,
                        player: UUID,
                        name: String,
                    ) = ticket
                },
            ),
        )
        core.onEnable()
        mock.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun recall(event: AnimalRecallEvent) = recall()

                @EventHandler
                fun spawn(event: AnimalSpawnRequest) {
                    event.isCancelled = !spawn
                }

                @EventHandler
                fun spawned(event: AnimalSpawned) = spawned()

                @EventHandler
                fun tame(event: AnimalTameEvent) {
                    event.isCancelled = !tame
                }
            },
            plugin,
        )
        drain()
    }

    @AfterEach
    fun stop() {
        core.onDisable()
        MockBukkit.unmock()
    }

    private fun drain() {
        core.ownerIndex()?.of(player.uniqueId)
        mock.scheduler.performOneTick()
    }

    private fun <T> CompletionStage<T>.await(): T {
        val future = toCompletableFuture()
        repeat(8) {
            if (future.isDone) return future.join()
            drain()
        }
        error("result never arrived")
    }

    private fun grant(key: String) = pets.grant(player, cat, "companion", key).await()

    private fun status() = (pets.getOwned(player.uniqueId).await() as CompanionRead.Ready).entries.single().status

    private fun activate(id: UUID) = pets.activate(player, id).await().outcome

    @Test
    fun `only current matching block and active binding report home`() {
        val id = grant("location").id
        assertEquals(CompanionOutcome.OK, activate(id))
        val body = checkNotNull(core.control().body(checkNotNull(binder.loaded(id))))
        val at = body.location
        val home = HomeAnchor(id, player.uniqueId, world.uid, at.blockX, at.blockY, at.blockZ)
        owners.home = home
        assertEquals(CompanionStatus.AT_HOME, status())
        for (away in listOf(
            home.copy(world = UUID(1, 2)),
            home.copy(owner = other.uniqueId),
            home.copy(x = home.x - 1),
            home.copy(y = home.y + 1),
            home.copy(z = home.z + 1),
        )) {
            owners.home = away
            assertEquals(CompanionStatus.ACTIVE, status())
        }
        owners.home = home
        binder.release(body)
        assertEquals(CompanionStatus.UNLOADED, status())
    }

    @Test
    fun `owner travel ignores changed sessions profiles worlds and unloaded bindings`() {
        val id = grant("travel").id
        val from = player.location.clone().add(4.0, 0.0, 0.0)

        fun travel() = PlayerTeleportEvent(player, from, player.location).callEvent()
        plugin.dataFolder.resolve("config.yml").writeText("whistle: {on_travel: true}")
        assertFalse(core.reload().failed)
        travel()
        drain()
        assertEquals(0, owners.recalls)
        assertEquals(CompanionOutcome.OK, activate(id))
        val elsewhere = mock.addSimpleWorld("elsewhere").spawnLocation
        PlayerTeleportEvent(player, elsewhere, player.location).callEvent()
        PlayerTeleportEvent(player, from, player.location).apply { isCancelled = true }.callEvent()
        PlayerTeleportEvent(player, player.location, from).callEvent()
        drain()
        assertEquals(0, owners.recalls)
        travel()
        assertFalse(core.reload().failed)
        drain()
        assertEquals(0, owners.recalls)
        travel()
        drain()
        assertEquals(1, owners.recalls)
        travel()
        binder.release(checkNotNull(core.control().body(checkNotNull(binder.loaded(id)))))
        drain()
        assertEquals(1, owners.recalls)
    }

    private fun database(): Database =
        core.javaClass
            .getDeclaredField("databaseValue")
            .apply { isAccessible = true }
            .get(core) as Database

    private fun street(): Individual {
        val body = bodies.cat(player.location)
        val policy = checkNotNull(core.profiles().resolve("street", cat))
        val data = Individual(UUID.randomUUID(), cat, null, 3, emptyMap(), profile = policy)
        IndividualCodec().write(body.persistentDataContainer, data)
        mock.registerEntity(body)
        binder.bind(body)
        return data
    }

    @Test
    fun `collection read waits for initial SQL load and shutdown releases waiting readers`() {
        val id = grant("before-load").id
        val db = database()

        fun service() = CoreCompanions(core, binder, core.spawner() as CoreSpawner, db, plugin) {}
        val gate = CountDownLatch(1)
        db.writer.submit { gate.await(10, TimeUnit.SECONDS) }
        val loading = service()
        val closing = service()
        try {
            val query = loading.getOwned(player.uniqueId)
            val interrupted = closing.getOwned(player.uniqueId)
            assertFalse(query.toCompletableFuture().isDone)
            closing.close()
            assertEquals(CompanionRead.Unavailable, interrupted.toCompletableFuture().get(1, TimeUnit.SECONDS))
            gate.countDown()
            assertEquals(id, (query.await() as CompanionRead.Ready).entries.single().id)
        } finally {
            gate.countDown()
            loading.close()
            closing.close()
        }
    }

    @Test
    fun `promotion rechecks destination veto after assignment callbacks`() {
        val source = street()
        var entered = false
        var denied = false
        core.profiles().restrict { profile, action, _ ->
            if (entered && profile.id == "street") denied = true
            if (action == ProfileAction.ENTER && profile.id == "companion") {
                entered = true
                !denied
            } else {
                true
            }
        }
        assertEquals(CompanionOutcome.STALE, pets.adopt(player, source.id, "companion").await().outcome)
        assertTrue(denied)
        assertEquals("street", binder.loaded(source.id)?.profile?.id)
        assertFalse(pets.managed(source.id))
    }

    @Test
    fun `terminal death supersedes a failed position before owner index reconciliation`() {
        val path = plugin.dataFolder.resolve("profiles/companion.yml")
        path.writeText(path.readText().replace("recovery-ticks: 25, ", ""))
        assertFalse(core.reload().failed)
        val id = grant("gone").id
        assertEquals(CompanionOutcome.OK, activate(id))
        val db = database()
        val index = checkNotNull(core.ownerIndex())
        val entry = checkNotNull(index.get(id))
        db.read {
            exec("CREATE TRIGGER offline BEFORE UPDATE ON owners_index BEGIN SELECT RAISE(FAIL, 'offline'); END")
        }
        index.position(entry.copy(x = 9.0))
        db.read { exec("DROP TRIGGER offline") }
        assertFalse(index.available())
        binder.forget(checkNotNull(binder.bodyOf(checkNotNull(binder.loaded(id)))))
        db.read { assertNull(indexedOwner(id)) }
        assertNull(index.get(id))
        assertTrue(index.of(player.uniqueId).isEmpty())
        assertEquals(CompanionStatus.DECEASED, status())
    }

    @Nested
    inner class DeathRecovery {
        private var deathTick = 0L

        private fun restart() {
            core.onDisable()
            mock.scheduler.cancelTasks(plugin)
            HandlerList.unregisterAll(plugin)
            core = MAnimalsCore(plugin, goals = GoalController { _, _ -> })
            owners = Owners(core)
            enable()
            core
                .ownerIndex()
                ?.of(player.uniqueId)
                ?.filterNot { it.id in owners.entries }
                ?.forEach(owners::inactive)
        }

        private fun failedDeath(): UUID {
            val id = grant("death").id
            assertEquals(CompanionOutcome.OK, activate(id))
            database().read {
                exec("CREATE TRIGGER blocked BEFORE UPDATE ON companions BEGIN SELECT RAISE(FAIL, 'offline'); END")
            }
            val body = checkNotNull(binder.activeBody(id))
            deathTick = core.gameTick()
            binder.forget(body)
            body.remove()
            drain()
            return id
        }

        private fun collection() = checkNotNull(core.identities()).session(player.uniqueId).companions().await()

        private fun terminal() {
            val path = plugin.dataFolder.resolve("profiles/companion.yml")
            path.writeText(path.readText().replace("recovery-ticks: 25, ", ""))
            assertFalse(core.reload().failed)
        }

        @Test
        fun `unconfirmed death never appears as an empty actor collection`() {
            val id = failedDeath()
            assertEquals(CompanionRead.Unavailable, collection())
            assertEquals(CompanionOutcome.UNCERTAIN, activate(id))
            database().read { exec("DROP TRIGGER blocked") }
            assertEquals(CompanionOutcome.ACTIVE_LIMIT, activate(grant("other").id))
        }

        @Test
        fun `restart retries a failed death with fresh body and original recovery deadline`() {
            val id = failedDeath()
            val journal = plugin.dataFolder.resolve("companion-deaths-pending/$id.pending")
            val evidence = journal.readBytes()
            restart()
            assertEquals(CompanionRead.Unavailable, collection())
            database().read { exec("DROP TRIGGER blocked") }
            restart()
            assertFalse(journal.exists())
            // Simulate a crash after the transaction committed but before its file was removed.
            journal.writeBytes(evidence)
            restart()
            assertFalse(journal.exists())
            val entry = (collection() as CompanionRead.Ready).entries.single()
            assertEquals(id, entry.id)
            assertEquals(CompanionStatus.RECOVERING, entry.status)
            assertEquals(deathTick + 25, entry.readyAtTick)
            assertArrayEquals(byteArrayOf(1), database().read { SqlCompanions(database()).data(id) })
            assertEquals(CompanionOutcome.COOLDOWN, activate(id))
            mock.scheduler.performTicks(25)
            assertEquals(CompanionOutcome.OK, activate(id))
            restart()
            assertEquals(CompanionStatus.ACTIVE, status())
        }

        @Test
        fun `terminal replay leaves a replacement owner intact`() {
            terminal()
            val id = failedDeath()
            database().read {
                exec("DROP TRIGGER blocked")
                exec("UPDATE owners_index SET owner = '${other.uniqueId}'")
            }
            restart()
            assertEquals(CompanionRead.Unavailable, collection())
            assertEquals(other.uniqueId, core.ownerIndex()?.get(id)?.owner)
        }

        @Test
        fun `restart replays terminal owner removal and releases both slots`() {
            terminal()
            val id = failedDeath()
            database().read {
                exec("DROP TRIGGER blocked")
                exec("CREATE TRIGGER blocked BEFORE DELETE ON owners_index BEGIN SELECT RAISE(IGNORE); END")
            }
            restart()
            assertEquals(CompanionRead.Unavailable, collection())
            assertEquals("ACTIVE", database().read { SqlCompanions(database()).get(id)?.state?.name })
            database().read { exec("DROP TRIGGER blocked") }
            restart()
            assertEquals(CompanionStatus.DECEASED, (collection() as CompanionRead.Ready).entries.single().status)
            assertNull(core.ownerIndex()?.get(id))
            owners.maximum = 1
            assertEquals(CompanionOutcome.OK, activate(grant("next").id))
        }

        @Test
        fun `interrupted dismissal replays only the death snapshot`() {
            val id = grant("dismissing").id
            assertEquals(CompanionOutcome.OK, activate(id))
            database().read {
                exec(
                    "CREATE TRIGGER blocked BEFORE UPDATE ON companions WHEN NEW.status = 'RECOVERING' " +
                        "BEGIN SELECT RAISE(FAIL, 'offline'); END",
                )
            }
            val body = checkNotNull(binder.activeBody(id))
            val request = pets.dismiss(player, id)
            binder.forget(body)
            body.remove()
            assertEquals(CompanionOutcome.STALE, request.await().outcome)
            database().read { exec("DROP TRIGGER blocked") }
            restart()
            assertEquals(CompanionStatus.RECOVERING, status())
            assertArrayEquals(byteArrayOf(2), database().read { SqlCompanions(database()).data(id) })
        }

        @ParameterizedTest
        @ValueSource(
            strings = ["revision = revision + 1", "body = NULL", "status = 'PENDING'", "owner_character = owner"],
        )
        fun `replay rejects changed metadata and retains evidence`(change: String) {
            val id = failedDeath()
            val before =
                database().read {
                    exec("DROP TRIGGER blocked")
                    exec("UPDATE companions SET $change")
                    SqlCompanions(database()).get(id)
                }
            repeat(2) {
                restart()
                assertEquals(CompanionRead.Unavailable, collection())
                assertEquals(before, database().read { SqlCompanions(database()).get(id) })
                assertArrayEquals(byteArrayOf(0), database().read { SqlCompanions(database()).data(id) })
            }
        }

        @Test
        fun `another database cannot consume the failed death`() {
            failedDeath()
            database().read { exec("DROP TRIGGER blocked") }
            val config = plugin.dataFolder.resolve("config.yml")
            config.writeText("db: {file: other.db}")
            restart()
            assertEquals(CompanionRead.Unavailable, collection())
            config.writeText("db: {file: manimals.db}")
            restart()
            assertEquals(CompanionStatus.RECOVERING, status())
        }
    }

    @Test
    fun `targeted interactions are blocked only during dismissal`() {
        val id = grant("interact").id
        assertEquals(CompanionOutcome.OK, activate(id))
        val animal = checkNotNull(binder.loaded(id))
        val body = checkNotNull(binder.bodyOf(animal))

        fun click() = PlayerInteractAtEntityEvent(player, body, Vector()).callEvent()
        assertTrue(click())
        var checks = 0
        var checkpointClick: Boolean? = null
        core.profiles().restrict { _, action, _ ->
            if (action == ProfileAction.CHANGE && ++checks == 2) checkpointClick = click()
            true
        }
        val pending = pets.dismiss(player, id)
        assertEquals(false, checkpointClick)
        assertFalse(click())
        owners.detached(id, OwnerStatus.UNKNOWN)
        assertEquals(CompanionOutcome.STALE, pending.await().outcome)
        assertTrue(click())
    }

    @Test
    fun `competing shop and active claims fail closed on missing reads and bad keys`() {
        owners.available = false
        assertEquals(CompanionRead.Unavailable, pets.getOwned(player.uniqueId).await())
        assertEquals(CompanionOutcome.UNAVAILABLE, grant("sale").outcome)
        owners.available = true
        assertEquals(CompanionOutcome.DENIED, grant("").outcome)
        assertEquals(CompanionOutcome.DENIED, pets.grant(player, "not qualified", "companion", "shop").await().outcome)
        assertEquals(CompanionOutcome.DENIED, pets.grant(player, cat, "missing", "x").await().outcome)
        owners.maximum = 1
        val request = pets.grant(player, "manimals:cat", "companion", "shop")
        assertEquals(CompanionOutcome.BUSY, grant("shop").outcome)
        assertEquals(CompanionOutcome.COLLECTION_LIMIT, grant("other").outcome)
        val id = request.await().id
        assertEquals(CompanionOutcome.REPLAYED, grant("shop").outcome)
        assertEquals(CompanionOutcome.CONFLICT, pets.grant(other, cat, "companion", "shop").await().outcome)
        assertEquals(CompanionStatus.DISMISSED, status())
        assertEquals(CompanionOutcome.DENIED, pets.activate(other, id).await().outcome)
        assertEquals(CompanionOutcome.UNLOADED, pets.recall(player, id).await().outcome)
        assertEquals(CompanionOutcome.DENIED, pets.dismiss(player, id).await().outcome)
        owners.maximum = 2
        val otherId = grant("other").id
        val queued = pets.activate(player, id)
        val competing = pets.activate(player, otherId)
        assertEquals(CompanionOutcome.OK, queued.await().outcome)
        assertEquals(CompanionOutcome.ACTIVE_LIMIT, competing.await().outcome)
        assertEquals(CompanionOutcome.BUSY, activate(id))
        assertEquals(CompanionOutcome.OK, pets.recall(player, id).await().outcome)
        assertEquals(CompanionOutcome.DENIED, pets.recall(other, id).await().outcome)
    }

    @Test
    fun `placement veto reload reentry and native cancellation leave a retryable snapshot`() {
        val id = grant("test").id
        owners.safe = false
        assertEquals(CompanionOutcome.UNSAFE, activate(id))
        owners.safe = true
        spawn = false
        assertEquals(CompanionOutcome.CANCELLED, activate(id))
        spawn = true
        bodies.place = false
        assertEquals(CompanionOutcome.CANCELLED, activate(id))
        bodies.place = true
        recall = {
            assertEquals(CompanionOutcome.BUSY, activate(id))
            owners.safe = false
        }
        assertEquals(CompanionOutcome.STALE, activate(id))
        owners.safe = true
        recall = { core.reload() }
        assertEquals(CompanionOutcome.STALE, activate(id))
        recall = {}
        val pending = pets.activate(player, id)
        owners.detached(id, OwnerStatus.UNKNOWN)
        assertEquals(CompanionOutcome.STALE, pending.await().outcome)
        assertNull(binder.loaded(id))
        assertEquals(CompanionOutcome.OK, activate(id))
        assertEquals(CompanionStatus.ACTIVE, status())
        assertFalse(core.profiles().change(checkNotNull(binder.loaded(id)), "legacy"))
        bodies.fail = true
        assertEquals(CompanionOutcome.UNAVAILABLE, pets.dismiss(player, id).await().outcome)
        bodies.fail = false
        val dismiss = pets.dismiss(player, id)
        owners.detached(id, OwnerStatus.UNKNOWN)
        assertEquals(CompanionOutcome.STALE, dismiss.await().outcome)
        assertEquals(CompanionStatus.UNKNOWN, status())
        assertEquals(CompanionOutcome.OK, pets.dismiss(player, id).await().outcome)
        assertEquals(CompanionOutcome.OK, activate(id))
    }

    @Test
    fun `promotion and transfer verify the binding and destination twice`() {
        val animal = street()
        val id = animal.id
        val body = checkNotNull(binder.bodyOf(animal))
        assertEquals(CompanionOutcome.DENIED, pets.transfer(player, id, other).await().outcome)
        assertEquals(CompanionOutcome.DENIED, pets.adopt(player, id, "legacy").await().outcome)
        tame = false
        assertEquals(CompanionOutcome.CANCELLED, pets.adopt(player, id, "companion").await().outcome)
        tame = true
        val pending = pets.adopt(player, id, "companion")
        binder.release(body)
        binder.bind(body)
        assertEquals("street", binder.loaded(id)?.profile?.id)
        assertEquals(CompanionOutcome.STALE, pending.await().outcome)
        binder.release(body)
        assertEquals(CompanionOutcome.UNLOADED, pets.adopt(player, id, "companion").await().outcome)
        binder.bind(body)
        assertEquals(CompanionOutcome.OK, pets.adopt(player, id, "companion").await().outcome)
        assertEquals(CompanionOutcome.DENIED, pets.adopt(player, id, "companion").await().outcome)
        assertEquals(CompanionOutcome.DENIED, pets.transfer(other, id, player).await().outcome)
        assertEquals(CompanionOutcome.DENIED, pets.transfer(player, id, player).await().outcome)
        val first = pets.transfer(player, id, other)
        val permission = other.addAttachment(plugin, "manimals.animals", false)
        assertEquals(CompanionOutcome.STALE, first.await().outcome)
        other.removeAttachment(permission)
        assertEquals(CompanionOutcome.OK, pets.transfer(player, id, other).await().outcome)
        assertEquals(other.uniqueId, core.ownerIndex()?.get(id)?.owner)
        assertEquals(CompanionOutcome.DENIED, pets.dismiss(player, id).await().outcome)
    }

    @Test
    fun `unload travel death and recovery preserve the original id`() {
        val id = grant("ticket").id
        assertEquals(CompanionOutcome.OK, activate(id))
        val body = checkNotNull(binder.bodyOf(checkNotNull(binder.loaded(id))))
        binder.release(body)
        assertEquals(CompanionStatus.UNLOADED, status())
        assertEquals(CompanionOutcome.UNLOADED, activate(id))
        assertEquals(CompanionOutcome.UNLOADED, pets.dismiss(player, id).await().outcome)
        binder.bind(body)
        PlayerChangedWorldEvent(player, world).callEvent()
        repeat(3) { drain() }
        assertEquals(CompanionStatus.DISMISSED, status())
        assertEquals(CompanionOutcome.OK, activate(id))
        binder.forget(checkNotNull(binder.bodyOf(checkNotNull(binder.loaded(id)))))
        assertEquals(CompanionStatus.RECOVERING, status())
        assertEquals(CompanionOutcome.COOLDOWN, activate(id))
        mock.scheduler.performTicks(30)
        assertEquals(CompanionOutcome.OK, activate(id))
        assertEquals(player.uniqueId, core.taming()?.owner(checkNotNull(binder.loaded(id))))
        assertTrue(player.disconnect())
        repeat(3) { drain() }
        assertNull(binder.loaded(id))
    }

    @Test
    fun `a reservation in another adoption callback cannot bypass the active cap`() {
        val one = street()
        val two = street()
        var first = true
        var nested: CompletionStage<dev.roxandi.manimals.api.CompanionResult>? = null
        core.profiles().restrict { _, _, _ ->
            if (first) {
                first = false
                nested = pets.adopt(player, two.id, "companion")
            }
            true
        }
        val result = pets.adopt(player, one.id, "companion").await()
        assertEquals(CompanionOutcome.OK, checkNotNull(nested).await().outcome)
        assertEquals(CompanionOutcome.ACTIVE_LIMIT, result.outcome)
        assertEquals(CompanionStatus.ACTIVE, status())
    }

    @Test
    fun `death before a stray promotion releases the provisional reservation`() {
        val source = street()
        val pending = pets.adopt(player, source.id, "companion")
        binder.forget(checkNotNull(binder.bodyOf(source)))
        assertEquals(CompanionOutcome.STALE, pending.await().outcome)
        assertFalse(pets.managed(source.id))
        assertTrue((pets.getOwned(player.uniqueId).await() as CompanionRead.Ready).entries.isEmpty())
    }

    @Test
    fun `missing profile quarantines a death without erasing the owner`() = missingPolicy("profiles/companion.yml")

    @Test
    fun `missing species quarantines a death without erasing the owner`() = missingPolicy("species/cat.yml")

    private fun missingPolicy(file: String) {
        val id = grant("missing").id
        assertEquals(CompanionOutcome.OK, activate(id))
        val body = checkNotNull(binder.bodyOf(checkNotNull(binder.loaded(id))))
        val path = plugin.dataFolder.resolve(file)
        val original = path.readText()
        assertTrue(path.delete())
        assertFalse(core.reload().failed)
        binder.forget(body)
        assertEquals(CompanionStatus.PENDING, status())
        assertEquals(player.uniqueId, core.ownerIndex()?.get(id)?.owner)
        path.writeText(original)
        assertFalse(core.reload().failed)
        assertEquals(CompanionOutcome.UNCERTAIN, activate(id))
        assertEquals(CompanionOutcome.ACTIVE_LIMIT, activate(grant("other").id))
    }

    @Test
    fun `failed death serialization quarantines the active slot and never restores the old purchase`() {
        val id = grant("first").id
        assertEquals(CompanionOutcome.OK, activate(id))
        val body = checkNotNull(binder.bodyOf(checkNotNull(binder.loaded(id))))
        bodies.fail = true
        binder.forget(body)
        assertEquals(CompanionStatus.PENDING, status())
        assertEquals(CompanionOutcome.UNCERTAIN, activate(id))
        assertEquals(CompanionOutcome.UNCERTAIN, grant("first").outcome)
        assertNull(binder.loaded(id))
    }

    @Test
    fun `a death while dismissing cannot be undone by stale confirmation`() {
        val id = grant("first").id
        assertEquals(CompanionOutcome.OK, activate(id))
        val body = checkNotNull(binder.bodyOf(checkNotNull(binder.loaded(id))))
        val request = pets.dismiss(player, id)
        binder.forget(body)
        assertEquals(CompanionOutcome.STALE, request.await().outcome)
        assertEquals(CompanionStatus.RECOVERING, status())
        assertEquals(CompanionOutcome.COOLDOWN, activate(id))
        mock.scheduler.performTicks(30)
        assertEquals(CompanionOutcome.OK, activate(id))
        assertEquals(id, binder.loaded(id)?.id)
    }

    @Test
    fun `grant admission rechecks permissions limit and prior session before confirming`() {
        val sale = pets.grant(player, cat, "companion", "shop")
        val deny = player.addAttachment(plugin, "manimals.animals", false)
        assertEquals(CompanionOutcome.STALE, sale.await().outcome)
        assertEquals(CompanionOutcome.DENIED, grant("shop").outcome)
        player.removeAttachment(deny)
        val reduced = pets.grant(player, cat, "companion", "shop")
        owners.maximum = 0
        assertEquals(CompanionOutcome.STALE, reduced.await().outcome)
        owners.maximum = 1
        val unavailable = pets.grant(player, cat, "companion", "shop")
        owners.available = false
        assertEquals(CompanionOutcome.STALE, unavailable.await().outcome)
        owners.available = true
        val id = grant("shop").id
        val activation = pets.activate(player, id)
        assertTrue(player.disconnect())
        assertEquals(CompanionOutcome.STALE, activation.await().outcome)
        assertNull(binder.loaded(id))
    }

    @Test
    fun `failure after placement quarantines the purchase without duplicating it`() {
        val identities = checkNotNull(core.identities())
        val role = CharacterIdentity(UUID.randomUUID(), UUID.randomUUID())
        var current = role
        identities.register { current }
        val id = grant("sale").id
        spawned = {
            database().read {
                exec("CREATE TRIGGER blocked BEFORE UPDATE ON companions BEGIN SELECT RAISE(FAIL, 'offline'); END")
            }
        }
        assertEquals(CompanionOutcome.UNCERTAIN, activate(id))
        assertEquals(CompanionStatus.PENDING, status())

        fun visible() = (identities.session(player.uniqueId).companions().await() as CompanionRead.Ready).entries
        assertEquals(CompanionStatus.PENDING, visible().single().status)
        current = CharacterIdentity(UUID.randomUUID(), UUID.randomUUID())
        assertTrue(visible().isEmpty())
        assertEquals(CompanionStatus.PENDING, status())
        assertEquals(CompanionOutcome.DENIED, activate(id))
        current = role.copy(session = UUID.randomUUID())
        assertEquals(CompanionOutcome.UNCERTAIN, grant("sale").outcome)
        assertEquals(CompanionOutcome.UNCERTAIN, activate(id))
        assertEquals(id, binder.loaded(id)?.id)
        assertEquals(1, binder.tracked())
        database().read { exec("DROP TRIGGER blocked") }
        assertEquals(CompanionOutcome.ACTIVE_LIMIT, activate(grant("other").id))
    }

    @Test
    fun `stale or cancelled placement and a changed owner index cannot create bodies`() {
        val id = grant("sale").id
        assertEquals(CompanionOutcome.CONFLICT, pets.grant(player, cat, "different", "sale").await().outcome)
        assertEquals(
            CompanionOutcome.CONFLICT,
            pets.grant(player, NamespacedId.of("fish"), "companion", "sale").await().outcome,
        )
        val current = checkNotNull(owners.entries.remove(id))
        assertEquals(CompanionOutcome.UNAVAILABLE, activate(id))
        assertEquals(CompanionStatus.UNKNOWN, status())
        owners.entries[id] = current
        val moving = pets.activate(player, id)
        player.teleport(player.location.add(10.0, 0.0, 0.0))
        assertEquals(CompanionOutcome.STALE, moving.await().outcome)
        val a = pets.activate(player, id)
        val b = pets.activate(player, id)
        owners.safe = false
        assertEquals(CompanionOutcome.UNSAFE, a.await().outcome)
        assertEquals(CompanionOutcome.UNSAFE, b.await().outcome)
        owners.safe = true
        core.ownerIndex()?.put(current.entry.copy(owner = other.uniqueId))
        assertEquals(CompanionOutcome.UNAVAILABLE, activate(id))
        assertNull(binder.loaded(id))
        assertEquals(CompanionOutcome.DENIED, pets.recall(player, UUID.randomUUID()).await().outcome)
        assertEquals(CompanionOutcome.DENIED, activate(UUID.randomUUID()))
        assertEquals(CompanionOutcome.DENIED, pets.dismiss(player, UUID.randomUUID()).await().outcome)
    }

    @Test
    fun `hard mode death is terminal and frees both slots`() {
        val path = plugin.dataFolder.resolve("profiles/companion.yml")
        path.writeText(path.readText().replace("recovery-ticks: 25, ", ""))
        assertFalse(core.reload().failed)
        val id = grant("ticket").id
        assertEquals(CompanionOutcome.OK, activate(id))
        val body = checkNotNull(binder.bodyOf(checkNotNull(binder.loaded(id))))
        binder.forget(body)
        assertEquals(CompanionStatus.DECEASED, status())
        assertNull(core.ownerIndex()?.get(id))
        assertEquals(CompanionOutcome.DENIED, activate(id))
        assertEquals(CompanionOutcome.REPLAYED, grant("ticket").outcome)
        assertEquals(CompanionOutcome.OK, activate(grant("another").id))
    }

    @Test
    fun `disabling prior to placement undoes a durable reservation and resolves every future`() {
        val id = grant("sale").id
        val service = pets
        val request = service.activate(player, id)
        drain()
        val query = service.getOwned(player.uniqueId)
        checkNotNull(binder.companionLifecycle).close()
        assertEquals(CompanionRead.Unavailable, query.await())
        assertEquals(CompanionOutcome.UNCERTAIN, request.await().outcome)
        assertEquals(CompanionOutcome.UNCERTAIN, service.dismiss(player, id).await().outcome)
        drain()
        assertNull(binder.loaded(id))
        val db = database()
        val table =
            dev.roxandi.manimals.core.db
                .SqlCompanions(db)
        assertEquals("DISMISSED", db.read { table.get(id)?.state?.name })
    }

    @Test
    fun `a failed SQL reservation cannot remove an existing body`() {
        val id = grant("failed").id
        assertEquals(CompanionOutcome.OK, activate(id))
        val db = database()
        db.read { exec("DROP TABLE companions") }
        assertEquals(CompanionOutcome.UNAVAILABLE, pets.dismiss(player, id).await().outcome)
        assertEquals(CompanionRead.Unavailable, pets.getOwned(player.uniqueId).await())
        assertEquals(id, binder.loaded(id)?.id)
    }

    @Nested
    inner class CollectionActions {
        @Test
        fun `collection has a permission checked text fallback and honors disabled adapters`() {
            val id = grant("text").id
            val args = listOf("collection")

            fun open() = commands.animals(player, args)
            assertTrue(open().isEmpty())
            repeat(3) { drain() }
            assertTrue(generateSequence(player::nextMessage).any { id.toString() in it && "Dismissed" in it })
            var calls = 0
            commands.openCollection = {
                calls++
                false
            }
            assertTrue(open().isEmpty())
            repeat(3) { drain() }
            assertTrue(generateSequence(player::nextMessage).any { id.toString() in it })
            commands.openCollection = {
                calls++
                true
            }
            assertTrue(open().isEmpty())
            player.addAttachment(plugin, "manimals.animals", false)
            assertTrue(open().isNotEmpty())
            assertTrue(commands.animals(mock.consoleSender, args).isNotEmpty())
            assertEquals(2, calls)
        }

        @Test
        fun `a native lead and rename require the current companion location and owner`() {
            val id = grant("lead").id
            assertEquals(CompanionOutcome.OK, activate(id))
            val body = checkNotNull(binder.activeBody(id))

            fun lead(who: Player) = PlayerInteractEntityEvent(who, body).callEvent()

            fun rename() = commands.animals(player, listOf("name", id.toString(), "Kit"))

            fun pet() = commands.animals(player, listOf("command", id.toString(), "pet"))
            other.inventory.setItemInMainHand(ItemStack(Material.LEAD))
            player.inventory.setItemInMainHand(ItemStack(Material.LEAD))
            assertTrue(lead(player))
            assertTrue("Queued" in pet().single())
            assertFalse(lead(other))
            val ordinary = rename()
            core.profiles().restrict { _, action, _ -> action != ProfileAction.CHANGE }.use {
                assertFalse(lead(player))
                assertFalse("Queued" in pet().single())
                assertTrue(rename() != ordinary)
            }
            player.inventory.setItemInMainHand(ItemStack(Material.NAME_TAG))
            assertFalse(lead(player))
            player.inventory.setItemInMainHand(ItemStack(Material.AIR))
            assertFalse(lead(player))
        }

        @Test
        fun `a queued text order reports a final result only to the same authorized owner`() {
            val id = grant("queue").id
            assertEquals(CompanionOutcome.OK, activate(id))

            fun order(change: () -> Unit) {
                ticket = CommandTicket()
                val reply = commands.animals(player, listOf("command", id.toString(), "sit"))
                assertTrue(reply.single().contains("Queued"))
                generateSequence(player::nextMessage).toList()
                ticket.finished.complete(PetCommandExecution.EXECUTED)
                change()
                repeat(2) { drain() }
            }
            order {}
            assertTrue(player.nextMessage().orEmpty().contains("responded"))
            val attachment = player.addAttachment(plugin)
            order { attachment.setPermission("manimals.animals", false) }
            assertNull(player.nextMessage())
            attachment.setPermission("manimals.animals", true)
            order { binder.release(checkNotNull(binder.activeBody(id))) }
            assertNull(player.nextMessage())
        }
    }

    @Test
    fun `starter and admin grants expose only the permitted commands`() {
        fun run(vararg args: String) = commands.animals(player, args.toList())
        assertTrue(run("starter").isNotEmpty())
        assertTrue(run("grant").isNotEmpty())
        assertTrue(run("activate", "short").isNotEmpty())
        assertTrue(run("pets").isEmpty())
        drain()
        val starter = player.addAttachment(plugin, "manimals.starter", true)
        player.addAttachment(plugin, "manimals.admin.grant", true)
        assertTrue(run("starter").isEmpty())
        player.removeAttachment(starter)
        repeat(3) { drain() }
        assertTrue(owners.entries.isEmpty())
        player.addAttachment(plugin, "manimals.starter", true)
        assertTrue(run("starter").isEmpty())
        repeat(3) { drain() }
        val id =
            owners.entries.keys
                .single()
                .toString()
        assertTrue(run("pets").isEmpty())
        assertTrue(run("activate", id).isEmpty())
        repeat(4) { drain() }
        owners.answer = RecallResult.FAILED
        assertTrue(run("recall", id).isEmpty())
        owners.answer = RecallResult.LOW_TRUST
        assertTrue(run("recall", id).isEmpty())
        assertTrue(run("transfer", id).isNotEmpty())
        assertTrue(run("adopt", id).isEmpty())
        assertTrue(run("dismiss", id).isEmpty())
        repeat(3) { drain() }
        assertTrue(run("grant", "nobody").isNotEmpty())
        assertTrue(run("grant", other.name).isNotEmpty())
        assertTrue(run("grant", other.name, "cat").isNotEmpty())
        assertTrue(run("grant", other.name, "bad!", "key").isNotEmpty())
        assertTrue(run("activate", "a".repeat(36)).isNotEmpty())
        assertTrue(run("adopt").isNotEmpty())
        assertTrue(commands.animals(mock.consoleSender, listOf("pets")).isNotEmpty())
        owners.available = false
        assertTrue(run("pets").isEmpty())
        owners.available = true
        assertTrue(run("grant", other.name, "cat", "store1").isEmpty())
        repeat(3) { drain() }
        assertEquals(2, owners.entries.size)
    }
}
