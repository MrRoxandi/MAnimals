package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalBirthEvent
import dev.roxandi.manimals.api.AnimalBondChangeEvent
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalOwnershipTransfer
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.AnimalRecallEvent
import dev.roxandi.manimals.api.AnimalTameEvent
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.BondReasons
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.CosmeticSlotSpec
import dev.roxandi.manimals.api.Imprint
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Offspring
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerIndex
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.Parents
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.api.Reproduction
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.modules.ownership.domain.OwnershipState
import dev.roxandi.manimals.modules.shared.ModuleRig
import dev.roxandi.manimals.modules.shared.RegionPolicy
import dev.roxandi.manimals.modules.shared.Reservation
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.permissions.Permission
import org.bukkit.permissions.PermissionDefault
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

private val HORSE = NamespacedId.of("horse")

private class QuietWorld : org.mockbukkit.mockbukkit.world.WorldMock() {
    override fun getChunkAtAsync(
        x: Int,
        z: Int,
        gen: Boolean,
        urgent: Boolean,
    ): java.util.concurrent.CompletableFuture<org.bukkit.Chunk> = error("recall must not load a chunk")
}

private class QuietHorse(
    server: org.mockbukkit.mockbukkit.ServerMock,
    id: UUID,
) : HorseMock(server, id) {
    var tethered = false

    override fun isLeashed() = tethered

    override fun getWidth() = 1.4

    override fun getHeight() = 1.6
}

private class Pony(
    override val id: UUID,
) : Animal {
    override var profile = AnimalProfile.LEGACY
    override val species = HORSE
}

private class Index : OwnerIndex {
    val entries = linkedMapOf<UUID, OwnedAnimal>()
    var beforeRead: () -> Unit = {}

    override fun put(entry: OwnedAnimal) {
        entries[entry.id] = entry
    }

    override fun remove(animal: UUID) {
        entries.remove(animal)
    }

    override fun of(owner: UUID): List<OwnedAnimal> {
        beforeRead()
        return entries.values.filter { it.owner == owner }
    }

    override fun get(animal: UUID): OwnedAnimal? {
        beforeRead()
        return entries[animal]
    }
}

private class FakeTaming(
    val rig: Rig,
) : Taming {
    val owners = mutableMapOf<UUID, UUID>()
    var trust = 100.0

    override fun owner(animal: Animal) = owners[animal.id]

    override fun trust(animal: Animal) = trust

    override fun tame(
        animal: Animal,
        player: UUID,
        method: String,
        trust: Double,
    ): Boolean {
        if (!AnimalTameEvent(animal, player, method).callEvent()) return false
        owners[animal.id] = player
        AnimalBondChangeEvent(animal, 0.0, trust, BondReasons.TAMED).callEvent()
        return true
    }

    override fun capture(
        animal: Animal,
        player: Player,
        base: Double,
        healthShare: Double,
    ) = false

    override fun addTrust(
        animal: Animal,
        delta: Double,
        reason: String,
    ) = trust

    override fun abandon(
        animal: Animal,
        reason: String,
    ): Boolean {
        owners.remove(animal.id) ?: return false
        AnimalBondChangeEvent(animal, 1.0, 0.0, reason).callEvent()
        return true
    }
}

private class Rig :
    MAnimals,
    AnimalControl,
    Animals {
    val regions =
        dev.roxandi.manimals.modules.shared
            .RegionServer()
    val server = MockBukkit.mock(regions)
    val world = QuietWorld().also { server.addWorld(it) }

    init {
        server.pluginManager.addPermission(Permission("manimals.animals", PermissionDefault.TRUE))
    }

    val index = Index()
    val taming = FakeTaming(this)
    val animals = mutableMapOf<UUID, Pair<Pony, QuietHorse>>()
    val data = mutableMapOf<UUID, Any>()
    var now = 0L
    var denied = false
    var deniedZ: Int? = null
    var deniedAtHead: String? = null
    var policy: RegionPolicy? = null

    override fun profiles() = policy

    var movement = MovementClass.GROUND
    var areas = emptySet<String>()

    fun landing(player: Player) {
        world.loadChunk(0, 0)
        player.teleport(Location(world, 8.5, 100.0, 8.5))
        for (x in 7..9) for (z in 9..11) world.getBlockAt(x, 99, z).type = Material.STONE
    }

    override fun protection(): ProtectionProvider =
        object : ProtectionProvider {
            override val id = NamespacedId.of("test")

            override fun regions(location: Location) = areas

            override fun allowed(
                flag: String,
                location: Location,
                player: Player?,
            ) = !denied && location.blockZ != deniedZ && !(location.blockY == 101 && flag == deniedAtHead)
        }

    fun add(
        n: Long,
        at: Double = 0.0,
    ): Pony {
        val id = UUID(1, n)
        val body = QuietHorse(server, UUID(2, n)).apply { location = Location(world, at, 100.0, 0.0) }
        world.loadChunk(body.location.blockX shr 4, 0)
        server.registerEntity(body)
        return Pony(id).also { animals[id] = it to body }
    }

    var reservation: Reservation? = null
    var homesOwner: OwnershipModule? = null

    override fun ownership() = homesOwner

    override fun companions() = reservation

    override fun gameTick() = now

    override fun animals(): Animals = this

    override fun control(): AnimalControl = this

    override fun taming(): Taming = taming

    var indexAvailable = true
    val imprints = mutableMapOf<UUID, Imprint>()

    override fun reproduction(): Reproduction =
        object : Reproduction {
            override fun imprint(animal: Animal) = imprints[animal.id]

            override fun breed(
                first: Animal,
                second: Animal,
                result: (Boolean) -> Unit,
            ) = error("not used")

            override fun castrate(animal: Animal) = false

            override fun hungerMultiplier(animal: Animal) = 1.0
        }

    override fun ownerIndex(): OwnerIndex? = index.takeIf { indexAvailable }

    override fun species(): Species =
        object : Species {
            override fun all() = listOf(get(HORSE))

            override fun get(id: NamespacedId) =
                CompiledSpecies(
                    id,
                    "Horse",
                    BodySpec.Vanilla(EntityType.HORSE),
                    movement,
                    emptyList(),
                    emptyList(),
                    emptyMap(),
                    emptyMap(),
                    emptySet(),
                    emptyMap(),
                    emptyMap(),
                    breeds = emptyMap(),
                    cosmeticSlots = emptyMap(),
                    maxAttached = null,
                    removedGoals = emptySet(),
                )
        }

    override fun spawner() = error("not used")

    override fun modules() = error("not used")

    override fun texts(): Texts =
        object : Texts {
            override fun line(
                key: String,
                player: Player?,
                values: Map<String, String>,
            ) = key
        }

    override fun card() = CardSettings()

    override fun get(entity: Entity): Animal? = animals.values.find { it.second == entity }?.first

    override fun loaded(id: UUID): Animal? = animals[id]?.first

    override fun body(animal: Animal): Mob? = animals[animal.id]?.second

    override fun needs(animal: Animal) = emptyMap<NamespacedId, Double>()

    override fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    ) = Unit

    override fun weight(animal: Animal) = 1.0

    override fun setWeight(
        animal: Animal,
        value: Double,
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

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> readData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
    ): T? = data[animal.id] as T?

    override fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ): Boolean {
        data[animal.id] = value
        return true
    }
}

abstract class OwnershipFixture {
    @TempDir
    lateinit var folder: Path

    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    protected fun module(
        rig: MAnimals,
        config: String = "limits: { default: 2 }",
        onEntity: (Entity, () -> Unit) -> Unit = { _, task -> task() },
        runAsync: (() -> Unit) -> Unit = { it() },
    ): OwnershipModule {
        Files.writeString(folder.resolve("config.yml"), config)
        val plugin = MockBukkit.createMockPlugin()
        val module = OwnershipModule(rig, plugin, folder, onEntity = onEntity, runAsync = runAsync)
        module.onLoad(CoreRegistries())
        module.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        return module
    }
}

class OwnershipIndexTest : OwnershipFixture() {
    @Test
    fun `a managed animal cannot borrow another incoming slot for a legacy transfer`() {
        val rig = Rig()
        module(rig, "limits: { default: 1 }")
        val recipient = rig.server.addPlayer().uniqueId
        val incoming = rig.add(1)
        val promoted = rig.add(2)
        rig.reservation = Reservation(recipient = recipient, incoming = incoming.id)
        assertFalse(AnimalTameEvent(promoted, recipient, "transfer").callEvent())
        assertTrue(AnimalTameEvent(incoming, recipient, "transfer").callEvent())
    }

    @Test
    fun `adoption occupies the last slot once and recovery retains the index`() {
        val rig = Rig()
        val module = module(rig, "limits: { default: 1 }")
        val owner = rig.server.addPlayer().uniqueId
        val pony = rig.add(1)
        val reservation = Reservation(recipient = owner, incoming = pony.id)
        rig.reservation = reservation
        pony.profile = AnimalProfile("street")
        assertFalse(module.canImprint(owner))
        assertFalse(AnimalTameEvent(pony, owner, "adopt").callEvent())
        pony.profile = AnimalProfile(pony.profile, false, null, true)
        assertFalse(AnimalTameEvent(pony, owner, "feeding").callEvent())
        assertTrue(AnimalTameEvent(pony, owner, "adopt").callEvent())
        pony.profile = AnimalProfile.LEGACY
        assertTrue(rig.taming.tame(pony, owner, "transfer", 10.0))
        module.onForget(pony)
        assertEquals(owner, rig.index.get(pony.id)?.owner)
        reservation.pending = false
        module.onForget(pony)
        assertNull(rig.index.get(pony.id))
    }

    @Test
    fun `inactive collection updates and activation use the same local whistle footprint`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer().also(rig::landing)
        val pony = rig.add(1)
        val body = checkNotNull(rig.body(pony))
        val row = OwnedAnimal(pony.id, player.uniqueId, HORSE, null, null, 0.0, 0.0, 0.0, 5)
        module.inactive(row)
        assertEquals(OwnerStatus.STORED, (module.ownedState(player.uniqueId) as OwnerRead.Ready).list.single().status)
        assertNull(module.landing(player, body, pony))
        for (blocked in listOf(ProfileAction.RECALL, ProfileAction.ENTER, ProfileAction.SPAWN)) {
            rig.policy = RegionPolicy { _, action, _ -> action != blocked }
            assertNull(module.landing(player, body, pony))
            rig.policy = RegionPolicy { _, action, at -> action != blocked || at.blockY != 101 }
            assertNull(module.landing(player, body, pony))
        }
        rig.policy = RegionPolicy { _, _, _ -> true }
        rig.denied = true
        assertNull(module.landing(player, body, pony))
        rig.denied = false
        rig.regions.foreignChunkX = 0
        assertNull(module.landing(player, body, pony))
        rig.regions.foreignChunkX = null
        assertEquals(10.5, module.landing(player, body, pony)?.z)
        assertTrue(player.disconnect())
        assertNull(module.landing(player, body, pony))
    }

    @Test
    fun `queued summon keeps a newer unload observation`() {
        val rig = Rig()
        val tasks = ArrayDeque<() -> Unit>()
        val module = module(rig, onEntity = { _, task -> tasks.addLast(task) })
        val player = rig.server.addPlayer()
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, player.uniqueId, "feeding", 90.0))
        val results = mutableListOf<Boolean>()
        module.summon(pony.id, player) { results += it }
        module.detached(pony.id, OwnerStatus.UNLOADED)
        rig.animals.remove(pony.id)
        tasks.single()()
        assertEquals(listOf(false), results)
        assertEquals(OwnerStatus.UNLOADED, (module.ownedState(player.uniqueId) as OwnerRead.Ready).list.single().status)
        module.summon(pony.id, player) { results += it }
        tasks.last()()
        assertEquals(OwnerStatus.UNKNOWN, (module.ownedState(player.uniqueId) as OwnerRead.Ready).list.single().status)
    }

    @Test
    fun `dormant ownership ignores events and mutations without erasing the index or grants`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer().uniqueId
        val helper = rig.server.addPlayer()
        val pony = rig.add(1)
        val body = checkNotNull(rig.body(pony))
        assertTrue(rig.taming.tame(pony, owner, "feeding", 10.0))
        assertTrue(module.grant(pony, helper.uniqueId, setOf(AccessRights.FEED)))
        val entry = checkNotNull(rig.index.get(pony.id))
        pony.profile = AnimalProfile("quiet")
        module.bound(pony)
        assertEquals(OwnerStatus.UNKNOWN, (module.ownedState(owner) as OwnerRead.Ready).list.single().status)
        assertFalse(module.can(pony, owner, AccessRights.MANAGE))
        assertFalse(module.grant(pony, helper.uniqueId, setOf(AccessRights.MANAGE)))
        assertFalse(module.revoke(pony, helper.uniqueId))
        assertFalse(module.rename(pony, "New"))
        assertFalse(module.release(pony))
        assertTrue(module.access(pony).isEmpty())
        assertFalse(AnimalTameEvent(pony, helper.uniqueId, "transfer").callEvent())
        module.transferred(AnimalOwnershipTransfer(pony, owner, helper.uniqueId))
        module.bond(AnimalBondChangeEvent(pony, 10.0, 0.0, BondReasons.RELEASED))
        module.born(AnimalBirthEvent(pony, Parents(null, null)))
        module.unloading(
            org.bukkit.event.world
                .EntitiesUnloadEvent(body.chunk, listOf(body)),
        )
        val click = PlayerInteractEntityEvent(helper, body, EquipmentSlot.HAND)
        module.interacted(click)
        assertFalse(click.isCancelled)
        assertEquals(entry, rig.index.get(pony.id))
        pony.profile = AnimalProfile.LEGACY
        module.bound(pony)
        assertEquals(owner, rig.index.get(pony.id)?.owner)
        assertEquals(setOf(AccessRights.FEED), module.access(pony)[helper.uniqueId])
    }

    @Test
    fun `missing body changes only the observation and retains the SQL entry`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, player.uniqueId, "feeding", 90.0))
        module.detached(pony.id, OwnerStatus.UNLOADED)
        rig.animals.remove(pony.id)
        var summoned: Boolean? = null
        module.summon(pony.id, player) { summoned = it }
        assertEquals(false, summoned)
        rig.taming.owners.remove(pony.id)
        module.bond(AnimalBondChangeEvent(pony, 90.0, 0.0, BondReasons.RELEASED))
        val row = (module.ownedState(player.uniqueId) as OwnerRead.Ready).list.single()
        assertEquals(OwnerStatus.UNKNOWN, row.status)
        assertEquals(row.entry, rig.index.get(pony.id))
    }

    @Test
    fun `a whistle cannot survive transfer away and back to the same owner during recall`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val other = rig.server.addPlayer()
        rig.landing(player)
        val pony = rig.add(1)
        val initial = rig.body(pony)?.location
        assertTrue(rig.taming.tame(pony, player.uniqueId, "feeding", 90.0))
        rig.server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun recall(event: AnimalRecallEvent) {
                    if (event.animal.id != pony.id) return
                    for (next in listOf(other, player)) {
                        val previous = rig.taming.owners.put(pony.id, next.uniqueId)
                        module.transferred(AnimalOwnershipTransfer(pony, checkNotNull(previous), next.uniqueId))
                    }
                }
            },
            MockBukkit.createMockPlugin(),
        )
        val results = mutableListOf<RecallResult>()
        module.recall(pony.id, player) { results += it }
        assertEquals(RecallResult.STALE, results.single())
        assertEquals(initial, rig.body(pony)?.location)
    }

    @Test
    fun `rejoining drops a late read even if the old task runs last`() {
        val rig = Rig()
        val tasks = ArrayDeque<() -> Unit>()
        val reads = OwnerReads(rig::ownerIndex, tasks::addLast) {}
        val owner = UUID(1, 2)
        reads.join(owner)
        val stale = reads.get(owner).toCompletableFuture()
        reads.leave(owner)
        reads.join(owner)
        tasks.removeLast()()
        rig.index.beforeRead = { error("stale read") }
        tasks.removeFirst()()
        assertEquals(OwnerRead.Unavailable, stale.getNow(null))
        assertTrue((reads.state(owner) as OwnerRead.Ready).list.isEmpty())
    }

    @Test
    fun `failed join and shutdown never publish an empty collection or complete a later session`() {
        val rig = Rig()
        val reads = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = reads::addLast)
        val player = rig.server.addPlayer()
        val owner = player.uniqueId
        val pending = module.getOwned(owner).toCompletableFuture()
        assertEquals(OwnerRead.Loading, module.ownedState(owner))
        assertFalse(pending.isDone)
        rig.index.beforeRead = { error("connection lost") }
        reads.removeFirst()()
        assertEquals(OwnerRead.Unavailable, pending.getNow(null))
        assertEquals(OwnerRead.Unavailable, module.ownedState(owner))
        val retry = module.getOwned(owner).toCompletableFuture()
        rig.index.beforeRead = {}
        reads.removeFirst()()
        assertTrue((retry.getNow(null) as OwnerRead.Ready).list.isEmpty())
        val old = module.getOwned(UUID(4, 4)).toCompletableFuture()
        module.onDisable()
        reads.removeFirst()()
        assertEquals(OwnerRead.Unavailable, old.getNow(null))
        assertEquals(OwnerRead.Unavailable, module.ownedState(owner))
    }

    @Test
    fun `binding repairs a stale owner and late transfer cannot undo it or erase grants`() {
        val rig = Rig()
        val previous = rig.server.addPlayer().uniqueId
        val actual = rig.server.addPlayer().uniqueId
        val pony = rig.add(1)
        rig.index.put(OwnedAnimal(pony.id, previous, HORSE, null, null, 0.0, 0.0, 0.0, 1))
        val module = module(rig)

        fun record(owner: UUID) = (module.ownedState(owner) as OwnerRead.Ready).list.single()
        assertEquals(OwnerStatus.UNKNOWN, record(previous).status)
        rig.taming.owners[pony.id] = actual
        module.bound(pony)
        assertTrue(module.owned(previous).isEmpty())
        val active = record(actual)
        assertEquals(OwnerStatus.ACTIVE, active.status)
        assertTrue(module.grant(pony, previous, setOf(AccessRights.FEED)))
        module.transferred(AnimalOwnershipTransfer(pony, actual, previous))
        assertEquals(actual, rig.index.get(pony.id)?.owner)
        assertTrue(previous in module.access(pony))
        module.detached(pony.id, OwnerStatus.UNLOADED)
        assertEquals(OwnerStatus.UNLOADED, record(actual).status)
        assertTrue(record(actual).revision > active.revision)
        assertEquals(actual, rig.index.get(pony.id)?.owner)
    }

    @Test
    fun `cold offline lookups queue one read and deny purchases until it completes`() {
        val rig = Rig()
        val reads = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = reads::addLast)
        val owner = UUID(7, 7)
        val pony = rig.add(1)
        var queries = 0
        rig.index.beforeRead = { queries++ }
        module.owned(owner)
        assertFalse(rig.taming.tame(pony, owner, "purchase", 0.0))
        assertEquals(0, queries)
        reads.single()()
        assertEquals(1, queries)
        assertTrue(rig.taming.tame(pony, owner, "purchase", 0.0))
    }

    @Test
    fun `unavailable index cannot rename or release a live animal`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer().uniqueId
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner, "feeding", 80.0))
        rig.indexAvailable = false
        assertFalse(module.rename(pony, "Changed"))
        assertFalse(module.release(pony))
        assertEquals(owner, rig.taming.owner(pony))
        assertNull((rig.data[pony.id] as OwnershipState).name)
    }

    @Test
    fun `manage without feed reaches bags and tools but never food`() {
        val rig = ModuleRig()
        val player = rig.server.addPlayer().apply { isSneaking = true }
        val body = checkNotNull(rig.server.getEntity(rig.pony.id))
        val actions =
            object : AnimalModule {
                override val id = NamespacedId.of("rp-interactions")
            }
        val services =
            object : MAnimals by rig, Modules {
                override fun modules(): Modules = this

                override fun all() = listOf(actions)

                override fun get(id: NamespacedId) = actions.takeIf { it.id == id }
            }
        val plugin = MockBukkit.createMockPlugin()
        val ownership = OwnershipModule(services, plugin, isFood = { _, stack -> stack.type == Material.SUGAR })
        ownership.onLoad(CoreRegistries())
        ownership.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        rig.skinOwner = UUID(1, 2)
        rig.slots = mapOf("bags" to CosmeticSlotSpec(0, emptyList(), 1))

        fun allowed(tool: Material): Boolean {
            player.inventory.setItemInMainHand(ItemStack(tool))
            return PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND).callEvent()
        }
        assertTrue(ownership.grant(rig.pony, player.uniqueId, setOf(AccessRights.MANAGE)))
        assertTrue(allowed(Material.CHEST))
        assertTrue(allowed(Material.BRUSH))
        assertTrue(allowed(Material.BOOK))
        assertTrue(allowed(Material.STICK))
        assertFalse(allowed(Material.SUGAR))
        assertFalse(allowed(Material.WHEAT))
        assertTrue(ownership.revoke(rig.pony, player.uniqueId))
        assertTrue(ownership.grant(rig.pony, player.uniqueId, setOf(AccessRights.FEED)))
        assertTrue(allowed(Material.SUGAR))
        assertFalse(allowed(Material.CHEST))
        assertFalse(allowed(Material.STICK))
    }

    @Test
    fun `a missing index refuses both a purchase and a transfer`() {
        val rig = Rig()
        module(rig)
        val pony = rig.add(1)
        val buyer = rig.server.addPlayer()
        rig.indexAvailable = false
        assertFalse(AnimalTameEvent(pony, buyer.uniqueId, "transfer").callEvent())
        assertFalse(rig.taming.tame(pony, buyer.uniqueId, "purchase", 0.0))
    }

    @Test
    @Tag("R-OWN-02")
    fun `the last slot is held for a hatchling until its first taming attempt`() {
        val rig = Rig()
        val module = module(rig, "limits: { default: 1 }")
        val player = rig.server.addPlayer()
        val owner = player.uniqueId
        val first = rig.add(1)
        assertTrue(module.canImprint(owner))
        rig.imprints[first.id] = Imprint(owner, 80.0, true)
        AnimalBirthEvent(first, Parents(null, null)).callEvent()
        assertFalse(module.canImprint(owner))
        assertFalse(rig.taming.tame(rig.add(2), owner, "purchase", 0.0))
        assertTrue(rig.taming.tame(first, owner, "imprinting", 80.0))
        assertFalse(module.canImprint(owner))
        player.addAttachment(MockBukkit.createMockPlugin(), "manimals.limit.2", true)
        assertTrue(module.canImprint(owner))
        assertTrue(module.release(first))
        assertTrue(rig.taming.tame(rig.add(3), owner, "purchase", 0.0))
        rig.indexAvailable = false
        assertFalse(module.canImprint(owner))
    }

    @Test
    @Tag("R-OWN-02")
    fun `a hatchling that dies or stays wild releases its slot`() {
        val rig = Rig()
        val module = module(rig, "limits: { default: 1 }")
        val owner = rig.server.addPlayer().uniqueId
        val first = rig.add(1)
        val second = rig.add(2)
        rig.imprints[first.id] = Imprint(owner, 80.0, true)
        rig.imprints[second.id] = Imprint(owner, 80.0, true)
        AnimalBirthEvent(first, Parents(null, null)).callEvent()
        module.onForget(first)
        assertTrue(module.canImprint(owner))
        AnimalBirthEvent(second, Parents(null, null)).callEvent()
        module.onSimulate(SimulationTurn(second, Lod.FULL, 1))
        assertTrue(module.canImprint(owner))
        rig.regions.local = false
        assertFalse(module.canImprint(owner))
    }

    @Test
    fun `the last slot in the chunk can imprint the animal already born in it`() {
        val rig = Rig()
        module(rig, "limits: { per_chunk: 1 }")
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, rig.server.addPlayer().uniqueId, "imprinting", 80.0))
    }

    @Test
    fun `unloading preserves the new chunk before the position flush`() {
        val rig = Rig()
        module(rig)
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, rig.server.addPlayer().uniqueId, "breaking", 80.0))
        val body = checkNotNull(rig.body(pony))
        body.teleport(Location(rig.world, 64.0, 100.0, 0.0))
        org.bukkit.event.world
            .EntitiesUnloadEvent(body.chunk, listOf(body))
            .callEvent()
        assertEquals(64.0, rig.index.get(pony.id)?.x)
    }

    @Test
    fun `disabled ownership still clears grants and index and refuses transfers`() {
        val rig = Rig()
        val module = module(rig)
        val a = rig.server.addPlayer().uniqueId
        val b = rig.server.addPlayer().uniqueId
        val pony = rig.add(1)
        rig.taming.tame(pony, a, "feeding", 10.0)
        assertTrue(module.grant(pony, b, setOf(AccessRights.FEED)))
        module.onDisable()
        dev.roxandi.manimals.modules.BuiltinModules
            .protectDisabled(rig, MockBukkit.createMockPlugin())
        assertFalse(AnimalTameEvent(pony, b, "transfer").callEvent())
        AnimalBondChangeEvent(pony, 10.0, 0.0, BondReasons.RELEASED).callEvent()
        assertTrue(module.access(pony).isEmpty())
        assertNull(rig.index.get(pony.id))
    }

    @Test
    fun `a transfer removes grants and replaces the owner index`() {
        val rig = Rig()
        val module = module(rig)
        val a = rig.server.addPlayer().uniqueId
        val b = rig.server.addPlayer().uniqueId
        val pony = rig.add(1)
        rig.taming.tame(pony, a, "feeding", 10.0)
        assertTrue(module.grant(pony, b, setOf(AccessRights.FEED)))
        assertTrue(rig.taming.tame(rig.add(2), b, "feeding", 10.0))
        assertTrue(AnimalTameEvent(pony, b, "transfer").callEvent())
        rig.taming.owners[pony.id] = b
        dev.roxandi.manimals.api
            .AnimalOwnershipTransfer(pony, a, b)
            .callEvent()
        assertEquals(b, rig.index.get(pony.id)?.owner)
        assertTrue(module.access(pony).isEmpty())
        rig.index.entries.remove(pony.id) // Simulate the queued SQL write not being visible yet.
        assertFalse(rig.taming.tame(rig.add(3), b, "feeding", 10.0))
        assertTrue(rig.taming.tame(rig.add(4), a, "feeding", 10.0))
    }
}

class OwnershipModuleTest : OwnershipFixture() {
    @Test
    @Tag("R-OWN-02")
    fun `taming stops at the limit of the player and the index follows`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val one = rig.add(1)
        val two = rig.add(2)
        val three = rig.add(3)
        assertTrue(rig.taming.tame(one, player.uniqueId, "feeding", 10.0))
        assertTrue(rig.taming.tame(two, player.uniqueId, "feeding", 10.0))
        assertFalse(rig.taming.tame(three, player.uniqueId, "feeding", 10.0))
        assertEquals(setOf(one.id, two.id), module.owned(player.uniqueId).map { it.id }.toSet())
        assertEquals(2, module.limit(player))
        player.addAttachment(MockBukkit.createMockPlugin(), "manimals.limit.5", true)
        assertEquals(5, module.limit(player))
        assertTrue(rig.taming.tame(three, player.uniqueId, "feeding", 10.0))
        module.onForget(one)
        assertEquals(setOf(two.id, three.id), module.owned(player.uniqueId).map { it.id }.toSet())
        player.addAttachment(MockBukkit.createMockPlugin(), "manimals.limit.5", false)
        assertFalse(rig.taming.tame(rig.add(6), player.uniqueId, "feeding", 10.0))
        module.onForget(two)
        assertTrue(rig.taming.tame(rig.add(5), player.uniqueId, "feeding", 10.0))
        // An offline buyer has the default limit.
        assertFalse(rig.taming.tame(rig.add(4), UUID(7, 7), "purchase", 0.0).not())
    }

    @Test
    @Tag("R-SIM-09")
    fun `a full chunk takes no new tame animal and no newborn`() {
        val rig = Rig()
        val module = module(rig, "limits: { default: 9, per_chunk: 2 }")
        val player = rig.server.addPlayer()
        rig.add(1)
        rig.add(2)
        assertFalse(rig.taming.tame(rig.add(3), player.uniqueId, "feeding", 10.0))
        val birth =
            AnimalBirthEvent.Pre(
                HORSE,
                Parents(null, null),
                Location(rig.world, 0.0, 100.0, 0.0),
                Offspring(emptyMap(), emptySet(), emptyMap()),
            )
        module.birth(birth)
        assertTrue(birth.isCancelled)
        val far =
            AnimalBirthEvent.Pre(
                HORSE,
                Parents(null, null),
                Location(rig.world, 500.0, 100.0, 0.0),
                Offspring(emptyMap(), emptySet(), emptyMap()),
            )
        module.birth(far)
        assertFalse(far.isCancelled)
    }

    @Test
    @Tag("R-OWN-01")
    fun `the owner grants rights and a family group shares the feed right`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer()
        val friend = rig.server.addPlayer()
        val relative = rig.server.addPlayer()
        val pony = rig.add(1)
        assertFalse(module.grant(pony, friend.uniqueId, setOf(AccessRights.FEED)))
        rig.taming.tame(pony, owner.uniqueId, "feeding", 10.0)
        assertFalse(module.grant(pony, friend.uniqueId, setOf("fly")))
        assertFalse(module.grant(pony, owner.uniqueId, setOf(AccessRights.FEED)))
        assertTrue(module.grant(pony, friend.uniqueId, setOf(AccessRights.FEED)))
        assertEquals(mapOf(friend.uniqueId to setOf(AccessRights.FEED)), module.access(pony))
        assertTrue(module.can(pony, friend.uniqueId, AccessRights.FEED))
        assertFalse(module.can(pony, friend.uniqueId, AccessRights.RIDE))
        assertFalse(module.can(pony, relative.uniqueId, AccessRights.FEED))
        var lookups = 0
        module.addGroups(
            object : AccessGroupProvider {
                override val id = NamespacedId.of("family")

                override fun members(owner: UUID): Set<UUID> {
                    lookups++
                    return setOf(relative.uniqueId)
                }
            },
        )
        assertTrue(module.can(pony, owner.uniqueId, AccessRights.RIDE))
        assertTrue(module.can(pony, friend.uniqueId, AccessRights.FEED))
        assertFalse(module.can(pony, relative.uniqueId, AccessRights.MANAGE))
        assertEquals(0, lookups)
        assertTrue(module.can(pony, relative.uniqueId, AccessRights.FEED))
        assertEquals(1, lookups)
        assertTrue(module.revoke(pony, friend.uniqueId))
        assertFalse(module.revoke(pony, friend.uniqueId))
    }

    @Test
    @Tag("R-OWN-04")
    fun `releasing makes the animal wild and clears its owner, access and name`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer()
        val pony = rig.add(1)
        assertFalse(module.release(pony))
        assertFalse(module.rename(pony, "Bella"))
        rig.taming.tame(pony, owner.uniqueId, "feeding", 10.0)
        assertTrue(module.rename(pony, "  Bella "))
        assertEquals("Bella", module.owned(owner.uniqueId).single().name)
        assertEquals("Bella", (rig.data[pony.id] as OwnershipState).name)
        module.grant(pony, UUID(5, 5), setOf(AccessRights.FEED))
        assertTrue(module.release(pony))
        assertNull(rig.taming.owner(pony))
        assertEquals(emptyList<OwnedAnimal>(), module.owned(owner.uniqueId))
        assertEquals(OwnershipState(), rig.data[pony.id])
    }

    @Test
    @Tag("R-OWN-01")
    fun `a stranger cannot use an animal that belongs to someone else`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer()
        val stranger = rig.server.addPlayer()
        val pony = rig.add(1)
        val wild = rig.add(2)
        rig.taming.tame(pony, owner.uniqueId, "feeding", 10.0)

        fun click(
            who: Player,
            target: Entity,
        ) = PlayerInteractEntityEvent(who, target, EquipmentSlot.HAND).also(module::interacted)
        assertFalse(click(owner, rig.animals.getValue(pony.id).second).isCancelled)
        stranger.inventory.setItemInMainHand(ItemStack(Material.WHEAT))
        assertTrue(click(stranger, rig.animals.getValue(pony.id).second).isCancelled)
        assertFalse(click(stranger, rig.animals.getValue(wild.id).second).isCancelled)
        module.grant(pony, stranger.uniqueId, setOf(AccessRights.FEED))
        assertFalse(click(stranger, rig.animals.getValue(pony.id).second).isCancelled)
        stranger.inventory.setItemInMainHand(ItemStack(Material.BUCKET))
        assertTrue(click(stranger, rig.animals.getValue(pony.id).second).isCancelled)
        module.grant(pony, stranger.uniqueId, setOf(AccessRights.MILK))
        assertFalse(click(stranger, rig.animals.getValue(pony.id).second).isCancelled)

        fun hit(): Boolean {
            val source =
                org.bukkit.damage.DamageSource
                    .builder(org.bukkit.damage.DamageType.PLAYER_ATTACK)
                    .withCausingEntity(stranger)
                    .build()
            val hit =
                org.bukkit.event.entity.EntityDamageEvent(
                    rig.animals.getValue(pony.id).second,
                    org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                    source,
                    1.0,
                )
            module.damaged(hit)
            return hit.isCancelled
        }
        assertTrue(hit())
        module.grant(pony, stranger.uniqueId, setOf(AccessRights.SLAUGHTER))
        assertFalse(hit())
        stranger.inventory.setItemInMainHand(ItemStack(Material.GLASS_BOTTLE))
        stranger.addAttachment(MockBukkit.createMockPlugin(), "manimals.ownership.bypass", true)
        module.revoke(pony, stranger.uniqueId)
        assertFalse(click(stranger, rig.animals.getValue(pony.id).second).isCancelled)
    }

    @Test
    fun `a late join snapshot cannot undo a transfer release or more recent position`() {
        val animals = OnlineAnimals()
        val owner = UUID(1, 0)
        val first = OwnedAnimal(UUID(1, 1), owner, HORSE, null, null, 0.0, 0.0, 0.0, 1)
        val second = first.copy(id = UUID(1, 2), since = 2)
        val third = first.copy(id = UUID(1, 3), since = 3)
        animals.remove(first.id)
        animals.put(second.copy(x = 9.0, since = 50), false)
        animals.put(third.copy(since = 60), true)
        animals.loaded(listOf(first, second, third))
        val list = (animals.state() as OwnerRead.Ready).list
        assertEquals(listOf(second.copy(x = 9.0), third.copy(since = 60)), list.map { it.entry })
    }

    @Test
    fun `online limits lists and whistles stay off the database reader`() {
        val rig = Rig()
        val reads = ArrayDeque<() -> Unit>()
        val module = module(rig, runAsync = reads::addLast)
        rig.index.beforeRead = { error("unexpected synchronous read") }
        val player = rig.server.addPlayer()
        val pony = rig.add(1)
        assertFalse(module.canImprint(player.uniqueId))
        assertFalse(rig.taming.tame(pony, player.uniqueId, "purchase", 80.0))
        rig.index.beforeRead = {}
        reads.removeFirst()()
        rig.index.beforeRead = { error("unexpected synchronous read") }
        assertTrue(module.canImprint(player.uniqueId))
        assertTrue(rig.taming.tame(pony, player.uniqueId, "purchase", 80.0))
        assertEquals(pony.id, module.owned(player.uniqueId).single().id)
        rig.landing(player)
        var result: Boolean? = null
        module.summon(pony.id, player) { result = it }
        assertEquals(true, result)
        assertTrue(module.release(pony))
        assertTrue(module.owned(player.uniqueId).isEmpty())
    }

    @Test
    fun `a due herd never waits for the database reader`() {
        val rig = Rig()
        val module = module(rig, "owners_index: { flush: 1 }")
        val owner = rig.server.addPlayer()
        val herd = (1L..25L).map { rig.add(it) }
        herd.forEach { rig.taming.owners[it.id] = owner.uniqueId }
        rig.index.beforeRead = { error("the database reader is blocked") }
        rig.now = 1_200
        herd.forEach { module.onSimulate(SimulationTurn(it, Lod.FULL, 1)) }
        assertEquals(herd.size, rig.index.entries.size)
    }

    @Test
    @Tag("R-OWN-05")
    fun `the position of an owned animal is written again after the flush interval`() {
        val rig = Rig()
        val module = module(rig, "owners_index: { flush: 1 }")
        val owner = rig.server.addPlayer()
        val pony = rig.add(1)
        rig.taming.tame(pony, owner.uniqueId, "feeding", 10.0)
        rig.animals
            .getValue(pony.id)
            .second
            .teleport(Location(rig.world, 40.0, 100.0, 0.0))
        module.onSimulate(SimulationTurn(pony, Lod.FULL, 1))
        assertEquals(40.0, rig.index.get(pony.id)?.x)
        rig.animals
            .getValue(pony.id)
            .second
            .teleport(Location(rig.world, 50.0, 100.0, 0.0))
        module.onSimulate(SimulationTurn(pony, Lod.FULL, 1))
        assertEquals(40.0, rig.index.get(pony.id)?.x)
        rig.now = 1_200
        module.onSimulate(SimulationTurn(pony, Lod.FULL, 1))
        assertEquals(50.0, rig.index.get(pony.id)?.x)
        module.onForget(pony)
        module.onSimulate(SimulationTurn(rig.add(2), Lod.FULL, 1))
        module.onReload(
            object : ContentSnapshot {
                override val revision = 2L
            },
        )
        module.onDisable()
    }
}

private fun Location.lastLandingBlock() = blockX == 9 && blockZ == 11 && blockY == 101

class OwnershipHomeTest : OwnershipFixture() {
    @Test
    fun `the last home callback cannot remove earlier support or obstruct another column`() {
        val rig = Rig()
        val owner = rig.server.addPlayer().also(rig::landing)
        val homes = module(rig)
        rig.homesOwner = homes
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        pony.profile = AnimalProfile("pet", setOf("pet", "ownership", "taming"))
        owner.teleport(Location(rig.world, 8.5, 100.0, 10.5))
        val floor = rig.world.getBlockAt(7, 99, 9)
        val head = rig.world.getBlockAt(7, 101, 9)
        var change: () -> Unit = { floor.type = Material.AIR }
        rig.policy =
            RegionPolicy { _, action, at ->
                if (action == ProfileAction.RECALL && at.lastLandingBlock()) change()
                true
            }
        assertFalse(homes.set(pony.id, owner))
        assertEquals(Material.AIR, floor.type)
        floor.type = Material.STONE
        change = {}
        assertTrue(homes.set(pony.id, owner))
        change = { head.type = Material.STONE }
        assertNull(homes.destination(pony.id, owner.uniqueId))
        assertEquals(Material.STONE, head.type)
    }

    @Test
    fun `a region assignment is bound to the exact animal world and active owner record`() {
        val rig = Rig()
        val owner = rig.server.addPlayer().also(rig::landing)
        val homes = module(rig)
        rig.homesOwner = homes
        val pony = rig.add(1)
        val id = pony.id
        val actor = owner.uniqueId
        val other = rig.add(2)
        assertTrue(rig.taming.tame(pony, actor, "feeding", 100.0))
        assertTrue(rig.taming.tame(other, actor, "feeding", 100.0))
        pony.profile = AnimalProfile("pet", setOf("pet", "ownership", "taming"))
        other.profile = pony.profile
        owner.teleport(Location(rig.world, 8.5, 100.0, 10.5))
        rig.areas = setOf("yard")
        assertFalse(homes.set(id, owner, "yard"))
        rig.policy = RegionPolicy { _, _, _ -> true }
        assertTrue(homes.set(id, owner, "yard"))
        val saved = rig.data.getValue(id) as OwnershipState
        val home = checkNotNull(saved.home)
        assertEquals(home, homes.destination(id, actor))
        rig.data[other.id] = saved
        assertNull(homes.destination(other.id, actor))
        rig.data[id] = saved.copy(home = home.copy(world = UUID(8, 8)))
        assertNull(homes.destination(id, actor))
        rig.data[id] = saved.copy(home = home.copy(owner = UUID(7, 7)))
        assertNull(homes.destination(id, actor))
        rig.data[id] = saved
        rig.areas = emptySet()
        assertNull(homes.destination(id, actor))
        rig.areas = setOf("yard")
        rig.regions.local = false
        assertNull(homes.destination(id, actor))
        rig.regions.local = true
        rig.reservation = Reservation()
        assertNull(homes.destination(id, actor))
        rig.reservation?.pending = false
        assertEquals(home, homes.destination(id, actor))
        homes.detached(id, OwnerStatus.UNLOADED)
        assertNull(homes.destination(id, actor))
        rig.animals.remove(id)
        assertNull(homes.destination(id, actor))
        assertFalse(homes.clear(id, owner))
    }

    @Test
    fun `late changes to the actor bond or location cannot commit an assignment`() {
        val rig = Rig()
        val owner = rig.server.addPlayer().also(rig::landing)
        val homes = module(rig)
        rig.homesOwner = homes
        val pony = rig.add(1)
        val id = pony.id
        val actor = owner.uniqueId
        assertTrue(rig.taming.tame(pony, actor, "feeding", 100.0))
        pony.profile = AnimalProfile("pet", setOf("pet", "ownership", "taming"))
        val here = Location(rig.world, 8.5, 100.0, 10.5)
        owner.teleport(here)
        val access = owner.addAttachment(MockBukkit.createMockPlugin())
        var callback: () -> Unit = { access.setPermission("manimals.animals", false) }
        rig.policy =
            RegionPolicy { _, _, _ ->
                callback()
                true
            }
        assertFalse(homes.set(id, owner))
        access.setPermission("manimals.animals", true)
        callback = { owner.teleport(here.clone().add(1.0, 0.0, 0.0)) }
        assertFalse(homes.set(id, owner))
        owner.teleport(here)
        callback = { rig.taming.owners[id] = UUID(8, 9) }
        assertFalse(homes.set(id, owner))
        rig.taming.owners[id] = actor
        callback = { homes.detached(id, OwnerStatus.UNLOADED) }
        assertFalse(homes.set(id, owner))
        assertNull((rig.data[id] as OwnershipState).home)
    }

    @Test
    fun `home resolution checks footprint region permission and current profile`() {
        val rig = Rig()
        val owner = rig.server.addPlayer().also(rig::landing)
        val other = rig.server.addPlayer()
        val homes = module(rig)
        rig.homesOwner = homes
        rig.policy = RegionPolicy { _, _, _ -> true }
        val pony = rig.add(1)
        val id = pony.id
        assertFalse(homes.set(id, owner))
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        owner.teleport(Location(rig.world, 8.5, 100.0, 10.5))
        assertFalse(homes.set(id, owner))
        val profile = AnimalProfile("pet", setOf("pet", "ownership", "taming"))
        pony.profile = profile
        assertFalse(homes.set(id, owner, ""))
        assertFalse(homes.set(id, owner, "missing"))
        assertFalse(homes.set(id, other))
        assertTrue(homes.set(id, owner))
        val home = checkNotNull(homes.destination(id, owner.uniqueId))
        assertEquals(10, home.z)
        assertNull(homes.destination(id, other.uniqueId))
        rig.deniedAtHead = ProtectionFlags.PET_ENTER
        assertNull(homes.destination(id, owner.uniqueId))
        rig.deniedAtHead = null
        rig.deniedZ = 0
        assertFalse(homes.clear(id, owner))
        rig.deniedZ = null
        pony.profile = AnimalProfile("farm", setOf("taming", "ownership"))
        assertNull(homes.destination(id, owner.uniqueId))
        pony.profile = profile
        rig.policy =
            RegionPolicy { _, _, _ ->
                assertFalse(homes.clear(id, owner))
                true
            }
        assertEquals(home, homes.destination(id, owner.uniqueId))
        rig.world.getBlockAt(9, 99, 11).type = Material.AIR
        assertNull(homes.destination(id, owner.uniqueId))
        assertTrue(homes.clear(id, owner))
        assertFalse(homes.clear(id, owner))
        assertNull(homes.destination(id, owner.uniqueId))
    }
}

class OwnershipRecallTest : OwnershipFixture() {
    @Test
    fun `recall rechecks support after the final landing callback before teleporting`() {
        val rig = Rig()
        val owner = rig.server.addPlayer().also(rig::landing)
        val module = module(rig)
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        val start = rig.body(pony)?.location
        val floor = rig.world.getBlockAt(7, 99, 9)
        var checks = 0
        rig.policy =
            RegionPolicy { _, action, at ->
                if (action == ProfileAction.ENTER && at.lastLandingBlock() && ++checks == 2) floor.type = Material.AIR
                true
            }
        val results = mutableListOf<RecallResult>()
        module.recall(pony.id, owner) { results += it }
        assertEquals(2, checks)
        assertEquals(listOf(RecallResult.UNSAFE), results)
        assertEquals(start, rig.body(pony)?.location)
        floor.type = Material.STONE
        module.recall(pony.id, owner) { results += it }
        assertEquals(RecallResult.RECALLED, results.last())
    }

    @Test
    fun `a last landing veto callback revoking permission prevents travel`() {
        val rig = Rig()
        val owner = rig.server.addPlayer().also(rig::landing)
        val module = module(rig)
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        val start = rig.body(pony)?.location
        val access = owner.addAttachment(MockBukkit.createMockPlugin())
        var checked = 0
        rig.policy =
            RegionPolicy { _, action, at ->
                val landing = at.blockZ == 10 && at.blockX == 8 && at.blockY == 100
                if (action == ProfileAction.ENTER && landing) {
                    if (++checked == 2) access.setPermission("manimals.animals", false)
                }
                true
            }
        module.recall(pony.id, owner) { assertEquals(RecallResult.DENIED, it) }
        assertEquals(2, checked)
        assertEquals(start, rig.body(pony)?.location)
    }

    @Test
    fun `profile restrictions at source destination and landing veto recall without cooldown`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer().also(rig::landing)
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        val body = checkNotNull(rig.body(pony))
        val start = body.location
        val results = mutableListOf<RecallResult>()
        for ((action, z) in listOf(
            ProfileAction.RECALL to 0,
            ProfileAction.RECALL to 8,
            ProfileAction.ENTER to 8,
            ProfileAction.ENTER to 10,
        )) {
            rig.policy = RegionPolicy { _, requested, at -> requested != action || at.blockZ != z }
            module.recall(pony.id, owner) { results += it }
            assertEquals(RecallResult.REGION_DENIED, results.last(), "$action at $z")
            assertEquals(start, body.location)
        }
        rig.policy = RegionPolicy { _, _, _ -> true }
        module.recall(pony.id, owner) { results += it }
        assertEquals(RecallResult.RECALLED, results.last())
        assertEquals(10.5, body.location.z)
    }

    @Test
    fun `a queued summon cannot follow a transfer back to the original owner`() {
        val rig = Rig()
        val owner = rig.server.addPlayer().also(rig::landing)
        val other = rig.server.addPlayer()
        val queue = ArrayDeque<() -> Unit>()
        val module = module(rig, onEntity = { _, task -> queue.addLast(task) })
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        val results = mutableListOf<Boolean>()
        module.summon(pony.id, owner) { results += it }
        for (next in listOf(other, owner)) {
            val previous = rig.taming.owners.put(pony.id, next.uniqueId)
            module.transferred(AnimalOwnershipTransfer(pony, checkNotNull(previous), next.uniqueId))
        }
        queue.removeFirst()()
        assertEquals(listOf(false), results)
        assertEquals(0.0, rig.body(pony)?.location?.x)
    }

    @Test
    fun `legacy summon defers both live checks and completion to the player thread`() {
        val rig = Rig()
        val owner = rig.server.addPlayer().also(rig::landing)
        val queue = ArrayDeque<() -> Unit>()
        val module =
            module(rig, onEntity = { entity, task ->
                assertTrue(entity === owner)
                queue.addLast(task)
            })
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        val results = mutableListOf<Boolean>()
        module.summon(pony.id, owner) { results += it }
        assertTrue(results.isEmpty())
        assertEquals(0.0, rig.body(pony)?.location?.x)
        rig.taming.trust = 0.0
        queue.removeFirst()()
        assertEquals(listOf(false), results)
        module.summon(pony.id, owner) { results += it }
        rig.taming.trust = 100.0
        queue.removeFirst()()
        assertEquals(listOf(false, true), results)
        assertEquals(8.5, rig.body(pony)?.location?.x)
    }

    @Test
    fun `either protection flag at head height vetoes landing before and after the event`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer().also(rig::landing)
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        var events = 0
        rig.server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun recall(event: AnimalRecallEvent) {
                    assertEquals(pony.id, event.animal.id)
                    events++
                    rig.deniedAtHead = ProtectionFlags.RECALL
                }
            },
            MockBukkit.createMockPlugin(),
        )
        val results = mutableListOf<RecallResult>()
        rig.deniedAtHead = ProtectionFlags.PET_ENTER
        module.recall(pony.id, owner) { results += it }
        assertEquals(0, events)
        rig.deniedAtHead = null
        module.recall(pony.id, owner) { results += it }
        assertEquals(1, events)
        assertEquals(List(2) { RecallResult.REGION_DENIED }, results)
        assertEquals(0.0, rig.body(pony)?.location?.x)
    }

    @Test
    fun `recall refuses a denied actor tethered body unsafe support and a retired service`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer().also(rig::landing)
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        val body = rig.animals.getValue(pony.id).second
        val results = mutableListOf<RecallResult>()

        fun recall() = module.recall(pony.id, owner) { results += it }
        val attachment = owner.addAttachment(MockBukkit.createMockPlugin(), "manimals.animals", false)
        recall()
        owner.removeAttachment(attachment)
        body.tethered = true
        recall()
        body.tethered = false
        rig.world.getBlockAt(8, 99, 10).type = Material.MAGMA_BLOCK
        recall()
        owner.disconnect()
        recall()
        module.onDisable()
        recall()
        assertEquals(
            listOf(RecallResult.DENIED, RecallResult.BUSY, RecallResult.UNSAFE) + List(2) { RecallResult.UNAVAILABLE },
            results,
        )
        assertEquals(0.0, body.location.x)
    }

    @Test
    fun `aquatic recall needs water throughout the body volume`() {
        val rig = Rig()
        val module = module(rig)
        rig.movement = MovementClass.WATER
        val owner = rig.server.addPlayer().also(rig::landing)
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        val results = mutableListOf<RecallResult>()
        for (y in 100..101) {
            for (x in 7..9) for (z in 9..11) rig.world.getBlockAt(x, y, z).type = Material.WATER
            module.recall(pony.id, owner) { results += it }
        }
        assertEquals(listOf(RecallResult.UNSAFE, RecallResult.RECALLED), results)
    }

    @Test
    fun `a whistle never crosses worlds`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer()
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        owner.teleport(rig.server.addSimpleWorld("other").spawnLocation)
        val results = mutableListOf<Boolean>()
        module.summon(pony.id, owner) { results += it }
        assertEquals(listOf(false), results)
        assertEquals(rig.world, rig.body(pony)?.world)
    }

    @Test
    fun `a whistle respects a region veto and refuses an unsafe landing`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer().apply { teleport(Location(rig.world, 8.0, 100.0, 8.0)) }
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        rig.denied = true
        val results = mutableListOf<Boolean>()
        module.summon(pony.id, owner) { results += it }
        rig.denied = false
        module.summon(pony.id, owner) { results += it }
        assertEquals(listOf(false, false), results)
        assertEquals(0.0, rig.body(pony)?.location?.x)
    }

    @Test
    fun `every landing column must be local loaded inside the border and permitted`() {
        val rig = Rig()
        val module = module(rig)
        val owner = rig.server.addPlayer().also(rig::landing)
        val pony = rig.add(1, at = 5.0)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        val results = mutableListOf<RecallResult>()
        rig.deniedZ = 11
        module.recall(pony.id, owner) { results += it }
        rig.deniedZ = null
        // WorldBorderMock treats size as the radius, putting the edge at z=11.
        rig.world.worldBorder.setCenter(8.5, 5.0)
        rig.world.worldBorder.size = 6.0
        module.recall(pony.id, owner) { results += it }
        rig.world.worldBorder.size = 100.0
        rig.regions.foreignChunkX = 0
        module.recall(pony.id, owner) { results += it }
        rig.regions.foreignChunkX = null
        owner.teleport(Location(rig.world, 16.5, 100.0, 8.5))
        module.recall(pony.id, owner) { results += it }
        assertEquals(listOf(RecallResult.REGION_DENIED) + List(3) { RecallResult.UNSAFE }, results)
        assertFalse(rig.world.isChunkLoaded(1, 0))
        assertEquals(5.0, rig.body(pony)?.location?.x)
    }

    @Test
    fun `recall rechecks the exact landing and live bond after a cancellable event`() {
        val rig = Rig()
        val module = module(rig, "whistle: { range: 20, cooldown_ticks: 10 }")
        val owner = rig.server.addPlayer()
        rig.landing(owner)
        val pony = rig.add(1)
        assertTrue(rig.taming.tame(pony, owner.uniqueId, "feeding", 100.0))
        val body = checkNotNull(rig.body(pony))
        val initial = body.location
        var action: (AnimalRecallEvent) -> Unit = { it.isCancelled = true }
        rig.server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun recall(event: AnimalRecallEvent) = action(event)
            },
            MockBukkit.createMockPlugin(),
        )

        fun recall(): RecallResult {
            val results = mutableListOf<RecallResult>()
            module.recall(pony.id, owner) { results += it }
            return results.single()
        }
        val enabled = AnimalProfile("pet", setOf("ownership", "taming"), allowRecall = true, whistleTrust = 10.0)
        val disabled = AnimalProfile("pet", setOf("ownership", "taming"))
        rig.taming.trust = 10.0
        pony.profile = disabled
        assertEquals(RecallResult.DENIED, recall())
        pony.profile = enabled
        assertEquals(RecallResult.CANCELLED, recall())
        action = { pony.profile = disabled }
        assertEquals(RecallResult.STALE, recall())
        assertEquals(initial, body.location)
        pony.profile = AnimalProfile.LEGACY
        rig.taming.trust = 100.0
        action = { rig.indexAvailable = false }
        assertEquals(RecallResult.UNAVAILABLE, recall())
        rig.indexAvailable = true
        action = { rig.denied = true }
        assertEquals(RecallResult.REGION_DENIED, recall())
        rig.denied = false
        action = { owner.teleport(owner.location.add(1.0, 0.0, 0.0)) }
        assertEquals(RecallResult.STALE, recall())
        rig.landing(owner)
        action = { rig.world.getBlockAt(8, 101, 10).type = Material.STONE }
        assertEquals(RecallResult.UNSAFE, recall())
        rig.landing(owner)
        rig.world.getBlockAt(8, 101, 10).type = Material.AIR
        action = { rig.taming.owners[pony.id] = UUID(9, 9) }
        assertEquals(RecallResult.STALE, recall())
        assertEquals(initial, body.location)
        rig.taming.owners[pony.id] = owner.uniqueId
        action = { assertEquals(RecallResult.BUSY, recall()) }
        assertEquals(RecallResult.RECALLED, recall())
        assertEquals(10.5, body.location.z)
        assertEquals(owner.uniqueId, rig.index.get(pony.id)?.owner)
        assertEquals(10.5, rig.index.get(pony.id)?.z)
        assertEquals(RecallResult.COOLDOWN, recall())
        rig.now += 10
        rig.world.loadChunk(2, 0)
        body.teleport(Location(rig.world, 40.0, 100.0, 0.0))
        assertEquals(RecallResult.OUT_OF_RANGE, recall())
        rig.animals.clear()
        assertEquals(RecallResult.UNAVAILABLE, recall())
        assertEquals(owner.uniqueId, rig.index.get(pony.id)?.owner)
    }

    @Test
    fun `the whistle calls a loaded owned animal when the trust is high enough`() {
        val rig = Rig()
        val module = module(rig, "whistle: { trust: 50 }")
        val owner = rig.server.addPlayer().also(rig::landing)
        val stranger = rig.server.addPlayer()
        val pony = rig.add(1, at = 100.0)
        val results = mutableListOf<Boolean>()
        module.summon(pony.id, owner) { results += it }
        assertEquals(listOf(false), results)
        rig.taming.tame(pony, owner.uniqueId, "feeding", 10.0)
        rig.taming.trust = 10.0
        module.summon(pony.id, owner) { results += it }
        assertEquals(false, results.last())
        rig.taming.trust = 90.0
        rig.regions.local = false
        module.summon(pony.id, owner) { results += it }
        assertEquals(false, results.last())
        rig.regions.local = true
        module.summon(pony.id, stranger) { results += it }
        assertEquals(false, results.last())
        module.summon(pony.id, owner) { results += it }
        assertEquals(true, results.last())
        assertEquals(
            8.5,
            rig.animals
                .getValue(pony.id)
                .second.location.x,
        )
    }
}
