package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.CosmeticSlotSpec
import dev.roxandi.manimals.api.DeathCauses
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.animal.read
import dev.roxandi.manimals.core.animal.with
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.core.scheduler.nearbyEntities
import dev.roxandi.manimals.modules.ownership.OwnershipModule
import dev.roxandi.manimals.modules.shared.ModuleRig
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.YamlLoader
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

@Tag("R-RP-07")
class WorkersTest {
    private var activity = "activity/idle"
    private val checked = mutableListOf<String>()
    private val rig =
        object : ModuleRig() {
            override fun inState(
                animal: Animal,
                path: String,
            ) = (path == activity).also { checked += path }
        }
    private val plugin = MockBukkit.createMockPlugin("Workers")
    private val player = rig.server.addPlayer().apply { isSneaking = true }
    private val body = HorseMock(rig.server, rig.pony.id)
    private val memory = MemoryModule(rig, plugin)
    private val actions = InteractionModule(rig, plugin, ::nearbyEntities) { memory }

    @AfterEach
    fun stop() = MockBukkit.unmock()

    @Test
    fun `manage without feed reaches bags and tools but never food`() {
        val services =
            object : MAnimals by rig, Modules {
                override fun modules(): Modules = this

                override fun all() = listOf(actions)

                override fun get(id: NamespacedId) = actions.takeIf { it.id == id }
            }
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
    fun `an untrained player can train and a trainer gains configured trust once`() {
        rig.bodyOf = body
        val yaml = "professions: {trainer: 3, groom: 0.5}"
        val warnings = mutableListOf<String>()
        actions.settings = RpRules(YamlLoader.load("config.yml", yaml).root as MapNode, warnings::add)
        assertEquals(1, warnings.size)
        val stick = ItemStack(Material.STICK)
        assertTrue(actions.onInteract(rig.pony, player, stick))
        assertEquals(1.0, rig.trust)
        player.addAttachment(plugin, "manimals.profession.trainer", true)
        rig.pony.livedTicks += memory.settings.cooldown
        repeat(2) { actions.onInteract(rig.pony, player, stick) }
        assertEquals(4.0, rig.trust)
    }

    @Test
    fun `only an accessible pack animal in this region extends the lead`() {
        val here = Location(rig.world, 40.0, 100.0, 40.0)
        body.location = here
        val leader =
            object : HorseMock(rig.server, UUID(1, 2)) {
                override fun isLeashed() = true

                override fun getLeashHolder() = this@WorkersTest.player
            }
        leader.location = here.clone().add(2.0, 0.0, 0.0)
        rig.server.registerEntity(leader)
        val workers = Workers(rig, ::nearbyEntities)
        assertEquals(player, workers.hitch(body, player, 5.0))
        rig.slots = mapOf("bags" to CosmeticSlotSpec(0, emptyList(), 1))
        assertEquals(leader, workers.hitch(body, player, 5.0))
        rig.local = false
        assertEquals(player, workers.hitch(body, player, 5.0))
        rig.local = true
        rig.mayManage = false
        assertEquals(player, workers.hitch(body, player, 5.0))
    }

    @Test
    fun `working dogs only check commands on active turns and the configured interval`() {
        val turn = SimulationTurn(rig.pony, Lod.FULL, 1)
        actions.onSimulate(turn.copy(catchUp = true))
        actions.onSimulate(turn.copy(lod = Lod.SIMPLE))
        rig.pony.livedTicks = 1
        actions.onSimulate(turn)
        assertTrue(checked.isEmpty())
        rig.pony.livedTicks = actions.settings.interval
        rig.skinOwner = player.uniqueId
        rig.bodyOf = body
        body.location = Location(rig.world, 40.0, 100.0, 40.0)
        activity = "activity/watch"
        actions.onSimulate(turn)
        assertEquals(listOf(activity), checked)
        checked.clear()
        activity = "activity/gather"
        actions.onSimulate(turn)
        assertEquals(listOf("activity/watch", activity), checked)
    }

    @Test
    fun `a non canine watch state never searches for monsters`() {
        rig.skinOwner = player.uniqueId
        rig.bodyOf = body
        body.location = Location(rig.world, 40.0, 100.0, 40.0)
        activity = "activity/watch"
        val module = InteractionModule(rig, plugin, { _, _ -> error("unexpected guard patrol") })
        module.onSimulate(SimulationTurn(rig.pony, Lod.FULL, 1))
    }

    @Test
    fun `dogs exclude another owners herd and animals already on leads`() {
        val workers = Workers(rig, ::nearbyEntities)
        val leashed =
            object : HorseMock(rig.server, UUID(1, 2)) {
                override fun isLeashed() = true
            }
        val loose =
            object : HorseMock(rig.server, UUID(1, 3)) {
                override fun isLeashed() = false
            }
        rig.skinOwner = player.uniqueId
        assertFalse(workers.herdMember(loose, player.uniqueId))
        rig.speciesTags = setOf("herd")
        assertFalse(workers.herdMember(leashed, player.uniqueId))
        assertFalse(workers.herdMember(loose, UUID(0, 0)))
        assertTrue(workers.herdMember(loose, player.uniqueId))
    }

    @Test
    fun `disabled roleplay returns existing cargo once and unregisters at shutdown`() {
        val here = Location(rig.world, 40.0, 100.0, 40.0)
        val cleanup = RpCleanupModule(rig, plugin)
        cleanup.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        val cargo = ItemStack(Material.WHEAT, 12)
        rig.writeData(rig.pony, Bags, mapOf(3 to cargo))
        repeat(2) { AnimalDeathEvent(rig.pony, DeathCauses.PLAYER, player, here).callEvent() }
        assertTrue(checkNotNull(rig.readData(rig.pony, Bags)).isEmpty())
        val dropped = rig.world.entities.filterIsInstance<org.bukkit.entity.Item>()
        assertEquals(cargo, dropped.single().itemStack)
        cleanup.onDisable()
        rig.writeData(rig.pony, Bags, mapOf(3 to cargo))
        AnimalDeathEvent(rig.pony, DeathCauses.PLAYER, player, here).callEvent()
        assertEquals(cargo, rig.readData(rig.pony, Bags)?.get(3))
    }

    @Test
    fun `cargo drops exactly once on death`() {
        val here = Location(rig.world, 40.0, 100.0, 40.0)
        val cargo = ItemStack(Material.WHEAT, 12)
        rig.writeData(rig.pony, Bags, mapOf(3 to cargo))
        repeat(2) { actions.unloadBags(AnimalDeathEvent(rig.pony, DeathCauses.PLAYER, player, here)) }
        assertTrue(checkNotNull(rig.readData(rig.pony, Bags)).isEmpty())
        assertEquals(
            cargo,
            rig.world.entities
                .filterIsInstance<org.bukkit.entity.Item>()
                .single()
                .itemStack,
        )
    }

    @Test
    fun `an unknown bag version or slot cannot be silently overwritten`() {
        val section = body.persistentDataContainer.adapterContext.newPersistentDataContainer()
        assertThrows(IllegalArgumentException::class.java) { Bags.decode(Bags.version + 1, section) }
        val badSlot = org.bukkit.NamespacedKey("manimals", "slot_9")
        section.set(badSlot, org.bukkit.persistence.PersistentDataType.BYTE_ARRAY, byteArrayOf(1))
        assertThrows(IllegalArgumentException::class.java) { Bags.decode(Bags.version, section) }
    }

    @Test
    fun `a bag round trips two slots in individual data and requires management access`() {
        val chest = ItemStack(Material.CHEST)
        val inventory = player.inventory
        val cargo = ItemStack(Material.DIAMOND, 7)
        inventory.setItemInOffHand(cargo)
        assertFalse(actions.onInteract(rig.pony, player, chest))
        rig.slots = mapOf("bags" to CosmeticSlotSpec(0, emptyList(), 1))
        assertTrue(actions.onInteract(rig.pony, player, chest))
        assertTrue(rig.data.isEmpty())
        rig.skinOwner = player.uniqueId
        rig.mayManage = false
        assertTrue(actions.onInteract(rig.pony, player, chest))
        assertTrue(rig.data.isEmpty())
        rig.mayManage = true
        assertTrue(actions.onInteract(rig.pony, player, chest))
        assertTrue(inventory.itemInOffHand.type.isAir)
        inventory.heldItemSlot = 8
        inventory.setItemInOffHand(ItemStack(Material.EMERALD))
        actions.onInteract(rig.pony, player, chest)
        val pdc = body.persistentDataContainer
        val animal = Individual(rig.pony.id, rig.pony.species, null, 1L, emptyMap())
        val codec = IndividualCodec()
        codec.write(pdc, animal.with(Bags, checkNotNull(rig.readData(rig.pony, Bags)), pdc.adapterContext))
        rig.data.clear()
        rig.writeData(rig.pony, Bags, checkNotNull(codec.read(pdc)?.read(Bags)))
        player.isSneaking = false
        assertTrue(actions.onInteract(rig.pony, player, chest))
        assertEquals("rp.bags", player.nextMessage())
        player.isSneaking = true
        inventory.heldItemSlot = 0
        actions.onInteract(rig.pony, player, chest)
        assertEquals(cargo, inventory.itemInOffHand)
        assertEquals(Material.EMERALD, rig.readData(rig.pony, Bags)?.get(8)?.type)
    }
}
