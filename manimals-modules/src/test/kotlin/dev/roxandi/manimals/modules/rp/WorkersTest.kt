package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.CosmeticSlotSpec
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.animal.read
import dev.roxandi.manimals.core.animal.with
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
    private val rig = ModuleRig()
    private val plugin = MockBukkit.createMockPlugin("Workers")
    private val player = rig.server.addPlayer().apply { isSneaking = true }
    private val body = HorseMock(rig.server, rig.pony.id)
    private val memory = MemoryModule(rig, plugin)
    private val actions = InteractionModule(rig, plugin) { memory }

    @AfterEach
    fun stop() = MockBukkit.unmock()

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
        val workers = Workers(rig)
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
