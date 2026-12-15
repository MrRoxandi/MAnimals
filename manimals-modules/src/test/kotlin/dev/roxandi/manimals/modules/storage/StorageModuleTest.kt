package dev.roxandi.manimals.modules.storage

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.StoredAnimal
import dev.roxandi.manimals.api.StoredAnimals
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
) : Animal {
    override val species = HORSE
}

private class Table : StoredAnimals {
    val rows = linkedMapOf<UUID, StoredAnimal>()
    var refuse = false

    override fun put(entry: StoredAnimal): Boolean = !refuse && rows.putIfAbsent(entry.token, entry) == null

    override fun take(token: UUID) = rows.remove(token)

    override fun get(token: UUID) = rows[token]

    override fun of(owner: UUID) = rows.values.filter { it.owner == owner }
}

private class Rig :
    MAnimals,
    AnimalControl,
    Animals,
    Ownership {
    val server = MockBukkit.mock()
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

    override fun get(entity: Entity): Animal? = bodies[entity.uniqueId]?.let { Pony(entity.uniqueId) }

    override fun body(animal: Animal): Mob? = bodies[animal.id]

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
    ): StorageModule {
        val module =
            StorageModule(
                rig,
                MockBukkit.createMockPlugin(),
                Material.SADDLE,
                { byteArrayOf(9) },
                { _, at ->
                    if (!spawns) {
                        null
                    } else {
                        spawned++
                        rig.add(100L + spawned).let { rig.bodies.getValue(it.id).apply { teleport(at) } }
                    }
                },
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
        val event = PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, block, BlockFace.UP, hand)
        module.used(event)
        return event.isCancelled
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
    fun `right-clicking a block with the item lets the animal out and uses the item up`() {
        val rig = Rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val item = checkNotNull(module.store(rig.add(1), player))
        assertFalse(click(module, rig, ItemStack(Material.STONE)))
        assertFalse(click(module, rig, item, EquipmentSlot.OFF_HAND))
        assertTrue(click(module, rig, item))
        assertEquals(0, item.amount)
        assertEquals(1, spawned)
        module.onDisable()
    }
}
