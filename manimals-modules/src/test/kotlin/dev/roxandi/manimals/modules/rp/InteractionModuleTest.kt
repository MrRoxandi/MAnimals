package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.AnimalInteractionEvent
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.InteractionDefinition
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerRecord
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.ProtectionProvider
import dev.roxandi.manimals.api.providers.Vec3
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.core.scheduler.nearbyEntities
import dev.roxandi.manimals.modules.rp.domain.Memories
import dev.roxandi.manimals.modules.shared.MODEL
import dev.roxandi.manimals.modules.shared.ModuleRig
import dev.roxandi.manimals.modules.shared.RegionPolicy
import dev.roxandi.manimals.modules.shared.Reservation
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.YamlLoader
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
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
import java.util.UUID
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

class RoutedInteractionTest {
    private var revision = 1L
    private val reservation = Reservation(false)
    private val rig =
        object : ModuleRig() {
            override fun companions() = reservation

            override fun ownedState(player: UUID): OwnerRead {
                val entry = OwnedAnimal(pony.id, player, pony.species, null, world.uid, 0.0, 100.0, 0.0, 0)
                return OwnerRead.Ready(listOf(OwnerRecord(entry, OwnerStatus.ACTIVE, revision)))
            }
        }
    private val plugin = MockBukkit.createMockPlugin("Test")
    private val memory = MemoryModule(rig, plugin)
    private val player = rig.server.addPlayer()
    private val pony = rig.pony
    private val body = checkNotNull(rig.server.getEntity(pony.id)) as HorseMock
    private val actions = InteractionModule(rig, plugin, ::nearbyEntities, feed = { _, _ -> true }) { memory }
    private val profile = AnimalProfile("town", setOf("rp-memory", "rp-interactions", "feeding", "ownership"))
    private val snapshot =
        object : ContentSnapshot {
            override val revision = 1L
            override val interactions =
                listOf(
                    InteractionDefinition(
                        "town",
                        "click",
                        ItemRef("minecraft", "brush"),
                        "pet",
                        "town.pet",
                        null,
                        2,
                        "pet",
                    ),
                    InteractionDefinition(
                        "town",
                        "sneak",
                        ItemRef("minecraft", "brush"),
                        "feed",
                        null,
                        null,
                        null,
                        "feed",
                    ),
                )
        }

    init {
        body.location = Location(rig.world, 1.0, 100.0, 1.0)
        player.teleport(body.location)
        rig.bodyOf = body
        rig.skinOwner = player.uniqueId
        pony.profile = profile
        player.inventory.setItemInMainHand(ItemStack(Material.BRUSH))
        actions.onLoad(CoreRegistries())
        actions.onEnable(snapshot)
    }

    @AfterEach
    fun stop() = MockBukkit.unmock()

    private fun click() = assertFalse(PlayerInteractEntityEvent(player, body).callEvent())

    @Test
    fun `explicit gestures share the cooldown and replace material gestures only on the matching profile`() {
        click()
        assertEquals("rp.denied", player.nextMessage())
        player.addAttachment(plugin, "town.pet", true)
        actions.clicked(PlayerInteractAtEntityEvent(player, body, Vector()))
        assertTrue(rig.emitted.isEmpty())
        click()
        assertEquals("pet", player.nextMessage())
        assertEquals(listOf("rp", "petted"), rig.emitted)
        player.isSneaking = true
        pony.livedTicks++
        click()
        assertEquals("rp.unavailable", player.nextMessage())
        pony.livedTicks++
        click()
        assertEquals("feed", player.nextMessage())
        assertEquals(listOf("rp", "petted", "rp"), rig.emitted)
        assertEquals(0.1, memory.attitude(pony, player.uniqueId))
        assertFalse(actions.onInteract(pony, player, ItemStack(Material.FEATHER)))
        pony.profile = AnimalProfile("quiet")
        assertTrue(PlayerInteractEntityEvent(player, body).callEvent())
        pony.profile = AnimalProfile("worker", setOf("rp-interactions", "rp-memory"))
        assertFalse(actions.onInteract(pony, player, ItemStack(Material.IRON_NUGGET)))
        assertTrue(actions.onInteract(pony, player, ItemStack(Material.FEATHER)))
        pony.profile = AnimalProfile.LEGACY
        assertTrue(actions.onInteract(pony, player, ItemStack(Material.IRON_NUGGET)))
        actions.onDisable()
        assertTrue(PlayerInteractEntityEvent(player, body).callEvent())
    }

    @Test
    fun `veto listeners may change rights region actor binding and lifecycle revision`() {
        val access = player.addAttachment(plugin)
        access.setPermission("town.pet", true)
        var veto: (AnimalInteractionEvent) -> Unit = { it.isCancelled = true }
        rig.server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalInteractionEvent) = veto(event)
            },
            plugin,
        )
        click()
        veto = { revision++ }
        click()
        veto = { reservation.pending = true }
        click()
        reservation.pending = false
        veto = { rig.policy = RegionPolicy { _, _, _ -> false } }
        click()
        rig.policy = RegionPolicy { _, _, _ -> true }
        var allowed = true
        rig.guard =
            object : ProtectionProvider {
                override val id = pony.species

                override fun regions(location: Location) = emptySet<String>()

                override fun allowed(
                    flag: String,
                    location: Location,
                    player: Player?,
                ) = allowed
            }
        veto = { allowed = false }
        click()
        allowed = true
        veto = { rig.skinOwner = null }
        click()
        rig.skinOwner = player.uniqueId
        veto = { player.teleport(body.location.add(1.0, 0.0, 0.0)) }
        click()
        veto = { rig.bodyOf = null }
        click()
        rig.bodyOf = body
        veto = { player.inventory.setItemInMainHand(ItemStack(Material.BRUSH, 2)) }
        click()
        veto = { access.setPermission("town.pet", false) }
        click()
        access.setPermission("town.pet", true)
        veto = { player.isSneaking = true }
        click()
        player.isSneaking = false
        veto = { pony.profile = AnimalProfile("town", profile.capabilities) }
        click()
        assertTrue(rig.emitted.isEmpty())
        veto = {}
        click()
        assertEquals(listOf("rp", "petted"), rig.emitted)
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
    fun `only one matching main hand hit can apply a zone route and it must retain access`() {
        val body = checkNotNull(rig.server.getEntity(animal.id)) as HorseMock
        body.location = Location(rig.world, 1.0, 100.0, 1.0)
        player.teleport(body.location)
        rig.bodyOf = body
        val brush = ItemRef("clinic", "soft_brush")
        val router = RoutedClicks(rig) { stack -> brush.takeIf { stack.type == Material.BRUSH } }
        val route = InteractionDefinition("town", "click", brush, "brush", null, "neck", 1, "rp.brush")
        router.definitions = listOf(route)
        var zone = "neck"
        var applied = 0

        fun dispatch(event: PlayerInteractEntityEvent) =
            router.dispatch(event, { _, _ -> zone }) { _, _, _, _, action ->
                assertEquals(route, action)
                applied++
                true
            }

        fun hit() = PlayerInteractAtEntityEvent(player, body, Vector())
        assertFalse(dispatch(hit()))
        animal.profile = AnimalProfile("town", setOf("rp-memory", "rp-interactions"))
        assertFalse(dispatch(hit()))
        player.inventory.setItemInMainHand(ItemStack(Material.BRUSH))
        assertFalse(dispatch(PlayerInteractEntityEvent(player, body, EquipmentSlot.OFF_HAND)))
        player.isSneaking = true
        assertFalse(dispatch(hit()))
        player.isSneaking = false
        var revoke = true
        rig.server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun before(event: AnimalInteractionEvent) {
                    if (event.definition === route) {
                        assertTrue(dispatch(hit()))
                        rig.mayManage = !revoke
                    }
                }
            },
            plugin,
        )
        assertTrue(dispatch(hit()))
        assertEquals("rp.denied", player.nextMessage())
        assertEquals(0, applied)
        rig.mayManage = true
        revoke = false
        assertTrue(dispatch(hit()))
        val paired = PlayerInteractEntityEvent(player, body)
        assertTrue(dispatch(paired))
        assertTrue(paired.isCancelled)
        assertEquals(1, applied)
        assertNull(player.nextMessage())
        zone = "back"
        assertTrue(dispatch(hit()))
        assertEquals("rp.zone", player.nextMessage())
        assertTrue(dispatch(PlayerInteractEntityEvent(player, body)))
        assertNull(player.nextMessage())
        assertEquals(1, applied)
    }

    @Test
    fun `default companion lead respects profile entry and reevaluates management after vetoes`() {
        var leashed = false
        val body =
            object : HorseMock(rig.server, animal.id) {
                override fun isLeashed() = leashed

                override fun setLeashHolder(holder: org.bukkit.entity.Entity?): Boolean {
                    leashed = holder != null
                    return true
                }
            }
        body.location = Location(rig.world, 1.0, 100.0, 1.0)
        player.teleport(body.location)
        rig.bodyOf = body
        animal.profile = AnimalProfile("companion", setOf("rp-memory", "rp-interactions"))
        player.isSneaking = true
        player.inventory.setItemInMainHand(ItemStack(Material.LEAD, 2))
        val actions = InteractionModule(rig, plugin, ::nearbyEntities) { memory }
        val lead = player.inventory.itemInMainHand
        rig.policy = RegionPolicy { _, _, _ -> false }
        assertTrue(actions.onInteract(animal, player, lead))
        assertFalse(leashed)
        rig.policy =
            RegionPolicy { _, _, _ ->
                rig.mayManage = false
                true
            }
        assertTrue(actions.onInteract(animal, player, lead))
        assertFalse(leashed)
        assertEquals(2, lead.amount)
        assertTrue(rig.emitted.isEmpty())
        rig.mayManage = true
        rig.policy = RegionPolicy { _, _, _ -> true }
        assertTrue(actions.onInteract(animal, player, lead))
        assertTrue(leashed)
        assertEquals(1, lead.amount)
    }

    @Test
    fun `default model hits respect protection while legacy tools retain their behavior`() {
        val body = checkNotNull(rig.server.getEntity(animal.id)) as HorseMock
        body.location = Location(rig.world, 1.0, 100.0, 1.0)
        player.teleport(body.location)
        rig.bodyOf = body
        rig.backend.bones[MODEL] = setOf("hit#head")
        rig.backend.transforms["hit#head"] = ModelTransform(offset = Vec3(1.0, 101.0, 1.0))
        rig.guard =
            object : ProtectionProvider {
                override val id = animal.species

                override fun regions(location: Location) = emptySet<String>()

                override fun allowed(
                    flag: String,
                    location: Location,
                    player: Player?,
                ) = false
            }
        val actions = InteractionModule(rig, plugin, ::nearbyEntities) { memory }
        player.isSneaking = true
        player.inventory.setItemInMainHand(ItemStack(Material.BRUSH))
        animal.profile = AnimalProfile("companion", setOf("rp-memory", "rp-interactions"))
        val hit = PlayerInteractAtEntityEvent(player, body, Vector(0, 1, 0))
        actions.clicked(hit)
        assertTrue(hit.isCancelled)
        assertTrue(rig.emitted.isEmpty())
        animal.profile = AnimalProfile.LEGACY
        actions.clicked(PlayerInteractAtEntityEvent(player, body, Vector(0, 1, 0)))
        assertEquals(listOf("rp", "brushed"), rig.emitted)
    }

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
