package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.CosmeticSlotSpec
import dev.roxandi.manimals.api.DeathCauses
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.animal.read
import dev.roxandi.manimals.core.animal.with
import dev.roxandi.manimals.core.scheduler.nearbyEntities
import dev.roxandi.manimals.modules.shared.ModuleRig
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.YamlLoader
import org.bukkit.Location
import org.bukkit.Material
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
    fun `disabled worker tasks bags and profession bonuses leave base gestures available`() {
        rig.bodyOf = body
        rig.skinOwner = player.uniqueId
        rig.slots = mapOf("bags" to CosmeticSlotSpec(0, emptyList(), 1))
        val basic = InteractionModule(rig, plugin, ::nearbyEntities, enabled = { false }) { memory }
        player.addAttachment(plugin, "manimals.profession.trainer", true)
        assertTrue(basic.onInteract(rig.pony, player, ItemStack(Material.STICK)))
        assertEquals(1.0, rig.trust)
        assertFalse(basic.onInteract(rig.pony, player, ItemStack(Material.CHEST)))
        rig.pony.livedTicks = basic.settings.interval
        basic.onSimulate(SimulationTurn(rig.pony, Lod.FULL, 1))
        assertTrue(checked.isEmpty())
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
    fun `string only extends the lead into a caravan for an individual worker`() {
        val here = Location(rig.world, 40.0, 100.0, 40.0)
        val leader =
            object : HorseMock(rig.server, UUID(1, 2)) {
                override fun isLeashed() = true

                override fun getLeashHolder() = this@WorkersTest.player
            }
        leader.location = here.clone().add(2.0, 0.0, 0.0)
        rig.server.registerEntity(leader)
        val holders = mutableListOf<org.bukkit.entity.Entity?>()
        rig.bodyOf =
            object : HorseMock(rig.server, rig.pony.id) {
                override fun isLeashed() = false

                override fun setLeashHolder(holder: org.bukkit.entity.Entity?): Boolean = holders.add(holder)
            }.also { it.location = here }
        rig.slots = mapOf("bags" to CosmeticSlotSpec(0, emptyList(), 1))
        val capabilities = setOf("rp-memory", "rp-interactions")
        player.inventory.setItemInOffHand(ItemStack(Material.STRING))
        rig.pony.profile = AnimalProfile("pet", capabilities)
        assertTrue(actions.onInteract(rig.pony, player, ItemStack(Material.LEAD)))
        assertEquals(player, holders.single())
        rig.pony.livedTicks += memory.settings.cooldown
        rig.pony.profile = AnimalProfile("worker", capabilities + "workers")
        assertTrue(actions.onInteract(rig.pony, player, ItemStack(Material.LEAD)))
        assertEquals(leader, holders.last())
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
