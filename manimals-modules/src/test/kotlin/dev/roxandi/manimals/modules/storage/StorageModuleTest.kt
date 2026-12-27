package dev.roxandi.manimals.modules.storage

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.StoredAnimal
import dev.roxandi.manimals.api.StoredAnimals
import dev.roxandi.manimals.modules.shared.RegionPolicy
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.BlockFace
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

private val HORSE = NamespacedId.of("horse")

private class Pony(
    override val id: UUID,
    override var profile: AnimalProfile = AnimalProfile.LEGACY,
) : Animal {
    override val species = HORSE
}

private class Table : StoredAnimals {
    val rows = linkedMapOf<UUID, StoredAnimal>()
    var refuse = false

    override fun put(entry: StoredAnimal): Boolean = !refuse && rows.putIfAbsent(entry.token, entry) == null

    override fun take(token: UUID) = rows.remove(token)

    val pending = mutableMapOf<UUID, String?>()
    var outage = false

    override fun claim(
        token: UUID,
        expected: String?,
        pending: String?,
    ): Boolean {
        if (this.pending[token] != expected) return false
        this.pending[token] = pending
        return true
    }

    override fun confirm(
        token: UUID,
        pending: String,
    ): Boolean {
        check(!outage)
        return rows.remove(token) != null
    }

    override fun get(token: UUID) =
        rows[token]?.let {
            StoredAnimal(it.token, it.owner, it.species, it.name, it.data, it.tick, pending[token])
        }

    override fun of(owner: UUID) = rows.values.filter { it.owner == owner }
}

private class Rig :
    MAnimals,
    AnimalControl,
    Animals,
    Ownership {
    val regions =
        dev.roxandi.manimals.modules.shared
            .RegionServer()
    val server = MockBukkit.mock(regions)
    val plugin = MockBukkit.createMockPlugin()
    val world = server.addSimpleWorld("farm")
    val table = Table()
    val bodies = mutableMapOf<UUID, HorseMock>()
    var mayManage = true
    var withTable = true

    fun add(n: Long): Pony {
        val id = UUID(1, n)
        val body = HorseMock(server, id).apply { location = Location(world, 0.0, 100.0, 0.0) }
        server.registerEntity(body)
        bodies[id] = body
        return Pony(id)
    }

    override fun animals(): Animals = this

    override fun control(): AnimalControl = this

    override fun ownership(): Ownership = this

    override fun storedAnimals(): StoredAnimals? = table.takeIf { withTable }

    override fun species() = error("not used")

    override fun spawner() = error("not used")

    override fun modules() = error("not used")

    override fun texts() = error("not used")

    override fun card() = CardSettings()

    var policy: RegionPolicy? = null
    var restored: AnimalProfile? = null

    var reservation: dev.roxandi.manimals.modules.shared.Reservation? = null

    override fun companions() = reservation

    override fun profiles() = policy

    override fun get(entity: Entity): Animal? =
        restored?.let { Pony(entity.uniqueId, it) } ?: bodies[entity.uniqueId]?.let { Pony(entity.uniqueId) }

    override fun body(animal: Animal): Mob? = bodies[animal.id]

    var latest: Byte = 9
    var saved: Byte = 0

    override fun save(animal: Animal) {
        saved = latest
    }

    override fun needs(animal: Animal) = emptyMap<NamespacedId, Double>()

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) = Unit

    override fun emit(
        animal: Animal,
        event: String,
        args: Map<String, Any>,
    ) = Unit

    override fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    ) = Unit

    override fun weight(animal: Animal) = 1.0

    override fun setWeight(
        animal: Animal,
        value: Double,
    ) = Unit

    override fun <T : Any> readData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
    ): T? = null

    override fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ) = true

    override fun can(
        animal: Animal,
        player: UUID,
        right: String,
    ) = mayManage

    override fun access(animal: Animal) = emptyMap<UUID, Set<String>>()

    override fun grant(
        animal: Animal,
        player: UUID,
        rights: Set<String>,
    ) = false

    override fun revoke(
        animal: Animal,
        player: UUID,
    ) = false

    override fun release(animal: Animal) = false

    override fun rename(
        animal: Animal,
        name: String?,
    ) = false

    override fun owned(player: UUID) = emptyList<OwnedAnimal>()

    override fun limit(player: Player) = 1

    override fun addGroups(provider: AccessGroupProvider) = Unit

    override fun summon(
        animal: UUID,
        player: Player,
        done: (Boolean) -> Unit,
    ) = done(false)
}

@Tag("R-OWN-03")
@Suppress("DEPRECATION")
class StorageModuleTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    private var spawned = 0

    private fun module(
        rig: Rig,
        spawns: Boolean = true,
        runAsync: (() -> Unit) -> Unit = { it() },
        schedule: (Location, () -> Unit) -> Unit = { _, task -> task() },
    ): StorageModule {
        val module =
            StorageModule(
                rig,
                rig.plugin,
                Material.SADDLE,
                { byteArrayOf(rig.saved) },
                { bytes, at ->
                    rig.latest = bytes.single()
                    HorseMock(rig.server, UUID(2, 100L + spawned)).apply { location = at }
                },
                { body, _ ->
                    if (spawns) {
                        spawned++
                        rig.server.registerEntity(body as HorseMock)
                        rig.bodies[body.uniqueId] = body
                    }
                    spawns
                },
                runAsync,
                schedule,
            )
        module.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        return module
    }

    private fun click(
        module: StorageModule,
        rig: Rig,
        item: ItemStack,
        hand: EquipmentSlot = EquipmentSlot.HAND,
    ): Boolean {
        val player = rig.server.addPlayer()
        val block = rig.world.getBlockAt(5, 99, 5)
        player.inventory.setItemInMainHand(item)
        val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, block, BlockFace.UP, hand)
        module.used(event)
        if (hand == EquipmentSlot.HAND && event.isCancelled) assertTrue(player.inventory.itemInMainHand.type.isAir)
        return event.isCancelled
    }

    @Test
    fun `storage requires a current profile until the database write completes`() {
        val rig = Rig()
        val database = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = database::addLast)
        val player = rig.server.addPlayer()
        val pony = rig.add(1)
        pony.profile = AnimalProfile("quiet")
        assertNull(module.store(pony, player))
        val results = mutableListOf<Boolean>()
        module.storeAsync(pony, player, { true }) { results += it }
        assertTrue(database.isEmpty())
        pony.profile = AnimalProfile("farm", setOf("storage"))
        module.storeAsync(pony, player, { true }) { results += it }
        pony.profile = AnimalProfile("farm", setOf("storage"))
        database.removeFirst()()
        database.removeFirst()()
        assertEquals(listOf(false, false), results)
        assertTrue(rig.table.rows.isEmpty())
        assertFalse(rig.bodies.getValue(pony.id).isDead)
        assertFalse(player.inventory.contains(Material.SADDLE))
    }

    @Test
    fun `a frozen or denied release rolls back the claim and can be retried once`() {
        val rig = Rig()
        val module = module(rig)
        val reservation =
            dev.roxandi.manimals.modules.shared
                .Reservation()
        rig.reservation = reservation
        val pony = rig.add(1)
        val player = rig.server.addPlayer()
        assertNull(module.store(pony, player))
        reservation.pending = false
        val item = checkNotNull(module.store(pony, player))
        val token = checkNotNull(module.token(item))
        val at = rig.world.spawnLocation
        var denied: ProfileAction? = null
        rig.policy =
            RegionPolicy { profile, action, destination ->
                assertEquals("farm", profile.id)
                assertEquals(at, destination)
                action != denied
            }

        fun refused() {
            assertNull(module.release(item, at))
            assertNull(rig.table.pending[token])
            assertTrue(token in rig.table.rows)
            assertEquals(0, spawned)
        }
        refused()
        rig.restored = AnimalProfile("quiet")
        refused()
        rig.restored = AnimalProfile("farm", setOf("storage"))
        reservation.pending = true
        refused()
        reservation.pending = false
        denied = ProfileAction.SPAWN
        refused()
        denied = ProfileAction.ENTER
        refused()
        denied = null
        assertEquals("farm", module.release(item, at)?.profile?.id)
        assertNull(module.release(item, at))
        assertEquals(1, spawned)
        assertTrue(rig.table.rows.isEmpty())
    }

    @Test
    fun `refusal shutdown and missing animals never issue a saddle`() {
        val rig = Rig()
        val database = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = database::addLast)
        val player = rig.server.addPlayer()
        val pony = rig.add(1)
        val results = mutableListOf<Boolean>()

        fun start(target: Pony = pony) = module.storeAsync(target, player, { true }) { results += it }

        start(Pony(UUID(7, 7)))
        rig.withTable = false
        start()
        rig.withTable = true
        rig.mayManage = false
        start()
        assertTrue(database.isEmpty())
        rig.mayManage = true
        rig.table.refuse = true
        start()
        database.removeFirst()()
        rig.table.refuse = false
        start()
        assertNull(module.store(pony, player))
        module.onDisable()
        database.removeFirst()()
        database.removeFirst()()
        assertEquals(List(5) { false }, results)
        assertTrue(rig.table.rows.isEmpty())
        assertFalse(rig.bodies.getValue(pony.id).isDead)
        assertFalse(player.inventory.contains(Material.SADDLE))
    }

    @Test
    fun `changing horse inventory while storage is pending cancels the command`() {
        val rig = Rig()
        val database = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = database::addLast)
        val pony = rig.add(1)
        val body = rig.bodies.getValue(pony.id)
        body.inventory.saddle = ItemStack(Material.SADDLE)
        var stored: Boolean? = null
        module.storeAsync(pony, rig.server.addPlayer(), { true }) { stored = it }
        body.inventory.saddle = null
        database.removeFirst()()
        assertEquals(false, stored)
        assertFalse(body.isDead)
        database.removeFirst()()
        assertTrue(rig.table.rows.isEmpty())
    }

    @Test
    fun `command waits for durable storage and rechecks access and cargo before removal`() {
        val rig = Rig()
        val database = ArrayDeque<() -> Unit>()
        val region = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = database::addLast, schedule = { _, task -> region.addLast(task) })
        val player = rig.server.addPlayer()
        val pony = rig.add(1)
        val body = rig.bodies.getValue(pony.id)
        val results = mutableListOf<Boolean>()
        var same = true

        fun start() = module.storeAsync(pony, player, { same }) { results += it }

        start()
        assertTrue(rig.table.rows.isEmpty())
        assertFalse(body.isDead)
        start()
        assertEquals(1, database.size)
        database.removeFirst()()
        rig.mayManage = false
        region.removeFirst()()
        database.removeFirst()()
        assertTrue(rig.table.rows.isEmpty())
        rig.mayManage = true
        start()
        database.removeFirst()()
        same = false
        region.removeFirst()()
        database.removeFirst()()
        assertFalse(body.isDead)
        assertTrue(rig.table.rows.isEmpty())
        same = true
        start()
        database.removeFirst()()
        assertFalse(body.isDead)
        region.removeFirst()()
        assertTrue(body.isDead)
        assertTrue(player.inventory.contains(Material.SADDLE))
        assertEquals(listOf(false, false, false, true), results)
    }

    @Test
    fun `storing removes the animal and gives an item that holds the token`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val pony = rig.add(1)
        val item = checkNotNull(module.store(pony, player))
        assertEquals(Material.SADDLE, item.type)
        assertEquals(1, rig.table.rows.size)
        assertEquals(
            module.token(item),
            rig.table.rows.keys
                .single(),
        )
        assertTrue(rig.bodies.getValue(pony.id).isDead)
        assertTrue(player.inventory.contains(Material.SADDLE))
    }

    @Test
    fun `a stranger or a missing table or a refusing table stores nothing`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val pony = rig.add(1)
        rig.mayManage = false
        assertNull(module.store(pony, player))
        rig.mayManage = true
        rig.table.refuse = true
        assertNull(module.store(pony, player))
        rig.table.refuse = false
        rig.withTable = false
        assertNull(module.store(pony, player))
        assertNull(module.store(Pony(UUID(7, 7)), player))
        assertFalse(rig.bodies.getValue(pony.id).isDead)
    }

    @Test
    fun `latest changes survive immediate storage and a failed confirmation never duplicates the body`() {
        val rig = Rig()
        val module = module(rig)
        rig.latest = 42
        val item = checkNotNull(module.store(rig.add(1), rig.server.addPlayer()))
        rig.latest = 0
        val at = Location(rig.world, 1.0, 100.0, 1.0)
        rig.table.outage = true
        assertNull(module.release(item, at))
        assertEquals(42.toByte(), rig.latest)
        assertEquals(1, rig.table.rows.size)
        rig.table.outage = false
        assertNotNull(module(rig).release(item, at))
        assertEquals(1, spawned)
        assertTrue(rig.table.rows.isEmpty())
    }

    @Test
    fun `missing body after a failed confirmation cannot replay its inventory`() {
        val rig = Rig()
        val module = module(rig)
        val item = checkNotNull(module.store(rig.add(1), rig.server.addPlayer()))
        val at = Location(rig.world, 1.0, 100.0, 1.0)
        rig.table.outage = true
        assertNull(module.release(item, at))
        rig.bodies.getValue(UUID(2, 100)).remove()
        rig.table.outage = false
        assertNull(module(rig).release(item, at))
        assertEquals(1, spawned)
        assertEquals(1, rig.table.rows.size)
    }

    @Test
    fun `a legacy reservation cannot prove that the body never spawned`() {
        val rig = Rig()
        val module = module(rig)
        val item = checkNotNull(module.store(rig.add(1), rig.server.addPlayer()))
        val token = checkNotNull(module.token(item))
        assertTrue(rig.table.claim(token, null, "${UUID(8, 8)}:${rig.world.uid}:0:0"))
        rig.regions.foreignChunkX = 0
        assertNull(module(rig).release(item, Location(rig.world, 17.0, 100.0, 1.0)))
        rig.regions.foreignChunkX = 1
        assertNull(module(rig).release(item, Location(rig.world, 17.0, 100.0, 1.0)))
        assertEquals(0, spawned)
        rig.regions.foreignChunkX = null
        assertNull(module(rig).release(item, Location(rig.world, 1.0, 100.0, 1.0)))
        assertEquals(0, spawned)
        assertEquals(1, rig.table.rows.size)
    }

    @Test
    fun `denied item use leaves the saddle and snapshot untouched`() {
        val rig = Rig()
        val player = rig.server.addPlayer()
        val item = checkNotNull(module(rig).store(rig.add(1), player))
        player.inventory.setItemInMainHand(item)
        val block = rig.world.getBlockAt(5, 99, 5)
        val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, block, BlockFace.UP, EquipmentSlot.HAND)
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY)
        rig.server.pluginManager.callEvent(event)
        assertEquals(0, spawned)
        assertEquals(1, rig.table.rows.size)
        assertEquals(item, player.inventory.itemInMainHand)
    }

    @Test
    fun `a copy of the item does not spawn a second animal`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val item = checkNotNull(module.store(rig.add(1), player))
        val copy = item.clone()
        assertNotNull(module.release(item, Location(rig.world, 1.0, 100.0, 1.0)))
        assertNull(module.release(copy, Location(rig.world, 1.0, 100.0, 1.0)))
        assertEquals(1, spawned)
    }

    @Test
    fun `a plain item or a broken token lets nothing out`() {
        val rig = Rig()
        val module = module(rig)
        val at = Location(rig.world, 0.0, 100.0, 0.0)
        assertNull(module.release(ItemStack(Material.SADDLE), at))
        assertNull(module.token(ItemStack(Material.STONE)))
        val broken =
            ItemStack(Material.SADDLE).apply {
                editMeta {
                    it.displayName(
                        net.kyori.adventure.text.Component
                            .text("x"),
                    )
                }
            }
        assertNull(module.token(broken))
        val forged = module.token(checkNotNull(module.store(rig.add(1), rig.server.addPlayer())))
        assertNotNull(forged)
        rig.table.rows.clear()
        assertNull(
            module.release(
                ItemStack(Material.SADDLE).also { copy ->
                    copy.editMeta { meta ->
                        meta.persistentDataContainer.set(
                            org.bukkit.NamespacedKey(MockBukkit.createMockPlugin("other"), "stored"),
                            org.bukkit.persistence.PersistentDataType.STRING,
                            "not-a-uuid",
                        )
                    }
                },
                at,
            ),
        )
    }

    @Test
    fun `a refused spawn keeps the animal in the item`() {
        val rig = Rig()
        val player = rig.server.addPlayer()
        val module = module(rig, spawns = false)
        val item = checkNotNull(module.store(rig.add(1), player))
        assertNull(module.release(item, Location(rig.world, 1.0, 100.0, 1.0)))
        assertEquals(1, rig.table.rows.size)
    }

    @Test
    fun `a delayed saddle release rechecks the hand and claims the token once`() {
        val rig = Rig()
        val database = ArrayDeque<() -> Unit>()
        val region = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = database::addLast, schedule = { _, task -> region.addLast(task) })
        val player = rig.server.addPlayer()
        val item = checkNotNull(module.store(rig.add(1), player))
        val block = rig.world.getBlockAt(5, 99, 5)

        fun use() {
            player.inventory.setItemInMainHand(item.clone())
            val hand = player.inventory.itemInMainHand
            val event =
                PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, hand, block, BlockFace.UP, EquipmentSlot.HAND)
            module.used(event)
        }

        fun step() {
            database.removeFirst()()
            region.removeFirst()()
        }

        use()
        use()
        assertEquals(1, database.size)
        assertEquals(0, spawned)
        step()
        player.inventory.setItemInMainHand(ItemStack(Material.STONE))
        step()
        step()
        assertEquals(0, spawned)
        assertEquals(Material.STONE, player.inventory.itemInMainHand.type)
        assertNull(rig.table.pending[module.token(item)])
        use()
        repeat(2) { step() }
        assertFalse(player.inventory.contains(Material.SADDLE))
        player.inventory.heldItemSlot = 1
        step()
        assertEquals(1, spawned)
        assertTrue(rig.table.rows.isEmpty())
        assertFalse(player.inventory.contains(Material.SADDLE))
        assertTrue(player.inventory.itemInMainHand.type.isAir)
    }

    @Test
    fun `failed confirmation returns the reserved saddle without replacing the new held item`() {
        val rig = Rig()
        val database = ArrayDeque<() -> Unit>()
        val region = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = database::addLast, schedule = { _, task -> region.addLast(task) })
        val player = rig.server.addPlayer()
        val item = checkNotNull(module.store(rig.add(1), player))
        val block = rig.world.getBlockAt(5, 99, 5)
        val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, block, BlockFace.UP, EquipmentSlot.HAND)
        module.used(event)
        repeat(2) {
            database.removeFirst()()
            region.removeFirst()()
        }
        player.inventory.setItemInMainHand(ItemStack(Material.STONE))
        rig.table.outage = true
        database.removeFirst()()
        region.removeFirst()()
        assertEquals(Material.STONE, player.inventory.itemInMainHand.type)
        assertEquals(module.token(item), player.inventory.getItem(1)?.let(module::token))
        assertEquals(1, spawned)
    }

    @Test
    fun `shutdown returns a claimed saddle when the spawn task has not started`() {
        val rig = Rig()
        val database = ArrayDeque<() -> Unit>()
        val region = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = database::addLast, schedule = { _, task -> region.addLast(task) })
        val player = rig.server.addPlayer()
        val item = checkNotNull(module.store(rig.add(1), player))
        val block = rig.world.getBlockAt(5, 99, 5)
        val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, block, BlockFace.UP, EquipmentSlot.HAND)
        module.used(event)
        database.removeFirst()()
        region.removeFirst()()
        database.removeFirst()()
        assertNotNull(rig.table.pending[module.token(item)])
        module.onDisable()
        assertNull(rig.table.pending[module.token(item)])
        assertNotNull(module(rig).release(item, block.location))
        assertEquals(1, spawned)
    }

    @Test
    fun `right-clicking a block with the item lets the animal out and uses the item up`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val item = checkNotNull(module.store(rig.add(1), player))
        assertFalse(click(module, rig, ItemStack(Material.STONE)))
        assertFalse(click(module, rig, item, EquipmentSlot.OFF_HAND))
        assertTrue(click(module, rig, item))
        assertEquals(1, spawned)
        module.onDisable()
    }
}
