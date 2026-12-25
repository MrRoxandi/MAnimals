package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.Vec3
import dev.roxandi.manimals.core.scheduler.nearbyEntities
import dev.roxandi.manimals.modules.rp.domain.Memories
import dev.roxandi.manimals.modules.shared.MODEL
import dev.roxandi.manimals.modules.shared.ModuleRig
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.YamlLoader
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Vector
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.nio.file.Path
import kotlin.io.path.writeText

class MemoryModuleTest {
    private val rig = ModuleRig()
    private val plugin = MockBukkit.createMockPlugin("Test")
    private val memory = MemoryModule(rig, plugin)
    private val animal = rig.pony
    private val player = rig.server.addPlayer()

    @AfterEach
    fun stop() = MockBukkit.unmock()

    @Test
    fun `missing config defaults and malformed settings never enable broadcasts`(
        @TempDir dir: Path,
    ) {
        assertEquals(0.0, rules(dir) { error(it) }.radius)
        val warnings = mutableListOf<String>()
        dir.resolve("config.yml").writeText("rp: {emote_radius: NaN, carry_size: [large], hit_radius: unknown}")
        val config = rules(dir, warnings::add)
        assertEquals(3, warnings.size)
        assertEquals(0.0, config.radius)
        assertEquals(0.6, config.reach)
        assertEquals(0.8, config.carrySize)
    }

    @Test
    fun `invalid and future memory records are rejected`() {
        val container = player.persistentDataContainer
        assertThrows<IllegalArgumentException> { MemoryData.decode(1, container) }
        assertThrows<IllegalArgumentException> { MemoryData.decode(2, container) }
        for (row in listOf("unknown:x", "score:${player.uniqueId}:2", "score:${player.uniqueId}:-2")) {
            container.set(NamespacedKey("manimals", "records"), PersistentDataType.LIST.strings(), listOf(row))
            assertThrows<IllegalArgumentException> { MemoryData.decode(1, container) }
        }
    }

    @Test
    @Suppress("UnstableApiUsage", "DEPRECATION")
    fun `only actual damage changes memory and a scar is awarded once`() {
        val body = HorseMock(rig.server, animal.id)
        rig.backend.bones[MODEL] = setOf("scar#head")
        memory.settings = RpRules(YamlLoader.load("config.yml", "scars: {chance: 1}").root as MapNode)
        val source =
            org.bukkit.damage.DamageSource
                .builder(org.bukkit.damage.DamageType.PLAYER_ATTACK)
                .withCausingEntity(player)
                .withDirectEntity(player)
                .build()
        for (amount in listOf(0.0, 10.0, 10.0)) {
            memory.damaged(
                EntityDamageByEntityEvent(player, body, EntityDamageEvent.DamageCause.ENTITY_ATTACK, source, amount),
            )
        }
        assertEquals(-0.5, memory.attitude(animal, player.uniqueId))
        assertEquals(setOf("scar#head"), memory.scars(animal))
        val hidden = MemoryModule(rig, plugin, scarsEnabled = false)
        assertTrue(hidden.scars(animal).isEmpty())
        hidden.hurt(animal, player.uniqueId, 10.0)
        assertEquals(setOf("scar#head"), memory.scars(animal))
    }

    @Test
    fun `invalid values fall back independently and environmental damage has no attacker`() {
        val warnings = mutableListOf<String>()
        val config = "rp: {emote_radius: -1, cooldown_ticks: 0}\nscars: {chance: 2}\nmemory: {feed_gain: 0.3}"
        memory.settings = RpRules(YamlLoader.load("config.yml", config).root as MapNode, warnings::add)
        assertEquals(2, warnings.size)
        assertEquals(0.0, memory.settings.radius)
        assertEquals(0.25, memory.settings.chance)
        assertEquals(0.0, memory.attitude(animal, player.uniqueId))
        memory.fed(animal, player.uniqueId)
        memory.hurt(animal, null, 2.0)
        assertEquals(0.3, memory.attitude(animal, player.uniqueId))
        repeat(2) { assertTrue(memory.care(animal, player.uniqueId) { true }) }
        assertTrue(memory.scars(animal).isEmpty())
    }

    @Test
    @Tag("R-RP-08")
    fun `reload retains the scar and pair timeout without redrawing every turn`() {
        memory.settings = RpRules(YamlLoader.load("config.yml", "scars: {chance: 1}").root as MapNode)
        rig.backend.bones[MODEL] = setOf("scar#flank", "hit#head")
        memory.fed(animal, player.uniqueId)
        assertFalse(memory.care(animal, player.uniqueId) { false })
        animal.livedTicks = 50_000L
        assertTrue(memory.care(animal, player.uniqueId) { true })
        memory.hurt(animal, player.uniqueId, 10.0)
        val container = player.persistentDataContainer
        MemoryData.encode(rig.data.getValue(animal.id) as Memories, container)
        rig.data[animal.id] = MemoryData.decode(1, container)
        assertEquals(-0.1, memory.attitude(animal, player.uniqueId), 0.0001)
        assertFalse(memory.care(animal, player.uniqueId) { error("Repeated gesture") })
        animal.livedTicks += memory.settings.cooldown
        assertTrue(memory.care(animal, player.uniqueId) { true })
        assertEquals(setOf("scar#flank"), memory.scars(animal))
        repeat(2) { memory.onSimulate(SimulationTurn(animal, Lod.FULL, 1)) }
        assertEquals(listOf("visible scar#flank true"), rig.backend.journal)
    }
}

class InteractionModuleTest {
    private val rig = ModuleRig()
    private val plugin = MockBukkit.createMockPlugin("Test")
    private val memory = MemoryModule(rig, plugin)
    private val animal = rig.pony
    private val player = rig.server.addPlayer()

    @AfterEach
    fun stop() = MockBukkit.unmock()

    @Test
    fun `missing dependencies and failed pickup leave the cooldown available`() {
        val actions = InteractionModule(rig, plugin, ::nearbyEntities) { memory }
        val tool = ItemStack(Material.BUNDLE)
        player.isSneaking = true
        assertFalse(actions.onInteract(animal, player, tool))
        rig.bodyOf = HorseMock(rig.server, animal.id)
        assertFalse(InteractionModule(rig, plugin, ::nearbyEntities) { null }.onInteract(animal, player, tool))
        actions.onInteract(animal, player, tool)
        assertTrue(rig.emitted.isEmpty())
        assertTrue(actions.onInteract(animal, player, ItemStack(Material.CHEST_MINECART)))
        assertEquals(listOf("rp"), rig.emitted)
    }

    @Test
    fun `a bone gesture needs permission and a nearby hit anchor`() {
        val body = HorseMock(rig.server, animal.id).apply { location = Location(rig.world, 1.0, 100.0, 1.0) }
        rig.bodyOf = body
        rig.backend.bones[MODEL] = setOf("hit#head", "scar#neck")
        rig.backend.transforms["hit#head"] = ModelTransform(offset = Vec3(1.0, 101.0, 1.0))
        val actions = InteractionModule(rig, plugin, ::nearbyEntities) { memory }
        player.isSneaking = true
        player.inventory.setItemInMainHand(ItemStack(Material.BRUSH))
        actions.clicked(PlayerInteractAtEntityEvent(player, body, Vector()))
        assertTrue(rig.data.isEmpty())
        rig.mayManage = false
        actions.clicked(PlayerInteractAtEntityEvent(player, body, Vector(0, 1, 0)))
        assertTrue(rig.data.isEmpty())
        rig.mayManage = true
        actions.clicked(PlayerInteractAtEntityEvent(player, body, Vector(0, 1, 0)))
        assertEquals(listOf("rp", "brushed"), rig.emitted)
    }

    @Test
    fun `only one treat consumed and inspection reports scars to its viewer`() {
        rig.bodyOf = HorseMock(rig.server, animal.id)
        val actions = InteractionModule(rig, plugin, ::nearbyEntities) { memory }
        val sugar = ItemStack(Material.SUGAR, 2)
        assertFalse(actions.onInteract(animal, player, sugar))
        player.isSneaking = true
        assertFalse(actions.onInteract(animal, player, ItemStack(Material.STONE)))
        repeat(2) { actions.onInteract(animal, player, sugar) }
        assertEquals(1, sugar.amount)
        val viewer = rig.server.addPlayer().apply { isSneaking = true }
        assertTrue(actions.onInteract(animal, viewer, ItemStack(Material.BOOK)))
        assertEquals("rp.info", viewer.nextMessage())
        assertEquals(0.0, memory.attitude(animal, viewer.uniqueId))
        assertTrue(actions.onInteract(animal, viewer, sugar))
        assertEquals(1, sugar.amount)
    }

    @Test
    @Tag("R-RP-03")
    fun `only local bystanders see care and switching tools cannot farm it`() {
        val here = Location(rig.world, 0.0, 100.0, 0.0)
        rig.bodyOf = HorseMock(rig.server, animal.id).apply { location = here }
        player.teleport(here)
        player.isSneaking = true
        val near = rig.server.addPlayer().apply { teleport(here.clone().add(3.0, 0.0, 4.0)) }
        val far = rig.server.addPlayer().apply { teleport(here.clone().add(4.0, 0.0, 4.0)) }
        val actions = InteractionModule(rig, plugin, ::nearbyEntities) { memory }
        actions.settings = RpRules(YamlLoader.load("config.yml", "rp: {emote_radius: 5}").root as MapNode)
        assertTrue(actions.onInteract(animal, player, ItemStack(Material.FEATHER)))
        assertNotNull(near.nextMessage())
        assertNull(far.nextMessage())
        assertTrue(actions.onInteract(animal, player, ItemStack(Material.BRUSH)))
        assertNull(near.nextMessage())
        assertEquals(0.1, memory.attitude(animal, player.uniqueId))
    }
}
