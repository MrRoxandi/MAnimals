package dev.roxandi.manimals.modules.riding

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent
import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalMountEvent
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.CompanionEntry
import dev.roxandi.manimals.api.CompiledBreed
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.ControllerResolveEvent
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.Identities
import dev.roxandi.manimals.api.IdentityProvider
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.MovementController
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideReasons
import dev.roxandi.manimals.api.RidingSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.StageSpec
import dev.roxandi.manimals.api.TraitSpec
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.modules.shared.Guard
import dev.roxandi.manimals.modules.shared.HORSE
import dev.roxandi.manimals.modules.shared.MODEL
import dev.roxandi.manimals.modules.shared.ModuleRig
import dev.roxandi.manimals.modules.shared.Pony
import dev.roxandi.manimals.modules.shared.RegionPolicy
import org.bukkit.Input
import org.bukkit.Material
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Entity
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.player.PlayerInputEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.util.Vector
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.HorseMock
import org.mockbukkit.mockbukkit.entity.StorageMinecartMock
import java.util.UUID
import kotlin.math.hypot

/** A horse that keeps its passengers itself and stands on the ground. */
private class Mount(
    rig: ModuleRig,
    id: UUID,
) : HorseMock(rig.server, id) {
    val riders = mutableListOf<Entity>()
    var velocityNow = Vector()
    var yawNow = 0f

    var afterSeating: () -> Unit = {}
    var allowRemoval = true
    var removalCancelled = false

    override fun addPassenger(passenger: Entity): Boolean = riders.add(passenger).also { afterSeating() }

    override fun removePassenger(passenger: Entity): Boolean =
        allowRemoval && (removalCancelled || riders.remove(passenger))

    override fun getPassengers(): MutableList<Entity> = riders

    override fun eject(): Boolean = allowRemoval && riders.isNotEmpty().also { riders.clear() }

    var holder: Entity? = null
    var wet = false

    var grounded = true

    override fun isOnGround(): Boolean = grounded

    override fun isLeashed(): Boolean = holder != null

    override fun getLeashHolder(): Entity = checkNotNull(holder)

    override fun isInWater(): Boolean = wet

    override fun getVelocity(): Vector = velocityNow

    override fun setVelocity(velocity: Vector) {
        velocityNow = velocity
    }

    override fun setRotation(
        yaw: Float,
        pitch: Float,
    ) {
        yawNow = yaw
    }
}

private fun rig(spec: RidingSpec? = RidingSpec(requires = setOf("saddle"))): ModuleRig =
    ModuleRig().also { rig ->
        rig.riding = spec
        rig.trust = 80.0
        rig.wornIds = listOf("saddle")
        rig.bodyOf = Mount(rig, rig.pony.id)
    }

private fun module(rig: ModuleRig) = RidingModule(rig, MockBukkit.createMockPlugin("Test"))

private fun turn(rig: ModuleRig) = SimulationTurn(rig.pony, Lod.FULL, 1)

private class RiderSessions(
    rig: ModuleRig,
) : MAnimals by rig,
    Identities {
    private val selections = mutableMapOf<UUID, UUID>()

    fun switch(account: UUID) {
        selections[account] = UUID.randomUUID()
    }

    override fun identities() = this

    override fun register(provider: IdentityProvider) = error("unused")

    override fun session(account: UUID): ActorSession =
        object : ActorSession {
            override val account = account
            private val mounted = selections[account]

            override fun current() = mounted == selections[account]

            override fun allows(animal: UUID) = current()

            override fun allows(entry: CompanionEntry) = current()

            override fun allows(
                animal: UUID,
                right: String,
            ) = current()

            override fun companions() = error("unused")
        }
}

class RideLifecycleTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    @Test
    fun `controller callback remount cannot spend stamina or apply the previous seats input`() {
        val rig = rig()
        val sessions = RiderSessions(rig)
        val module = RidingModule(sessions, MockBukkit.createMockPlugin())
        val player = rig.server.addPlayer()
        val body = rig.bodyOf as Mount
        var remounted = false
        rig.server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun resolve(event: ControllerResolveEvent) {
                    if (remounted || event.animal != rig.pony) return
                    module.dismount(rig.pony)
                    sessions.switch(player.uniqueId)
                    remounted = module.mount(rig.pony, player) == null
                }
            },
            MockBukkit.createMockPlugin(),
        )
        assertNull(module.mount(rig.pony, player))
        module.steer(player, RideInput(forward = 1.0, sprint = true))
        module.onSimulate(turn(rig))
        assertTrue(remounted)
        assertEquals(player.uniqueId, module.driver(rig.pony))
        assertEquals(Vector(), body.velocityNow)
        assertEquals(1.0, module.stamina(rig.pony))
        module.steer(player, RideInput(forward = 1.0, sprint = true))
        module.onSimulate(turn(rig))
        assertTrue(body.velocityNow.z > 0 && module.stamina(rig.pony) < 1.0)
    }

    @Test
    fun `failed removal keeps the revoked seat inert until retry succeeds`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val body = rig.bodyOf as Mount
        rig.traits = mapOf("dash" to TraitSpec("dash", 0.1, true, 50.0, 5))
        rig.pony.traits = setOf("dash")
        assertNull(module.mount(rig.pony, player))
        module.steer(player, RideInput(forward = 1.0, sprint = true))
        body.allowRemoval = false
        rig.mayManage = false
        module.onSimulate(turn(rig))
        assertEquals(listOf(player), body.riders)
        assertEquals(listOf(player.uniqueId), module.riders(rig.pony))
        assertEquals(listOf("mount"), rig.emitted)
        assertNull(module.driver(rig.pony))
        rig.mayManage = true
        assertFalse(module.activate(rig.pony, player))
        module.steer(player, RideInput(forward = 1.0))
        module.onSimulate(turn(rig))
        assertEquals(Vector(), body.velocityNow)
        assertEquals(1.0, module.stamina(rig.pony))
        body.allowRemoval = true
        body.removalCancelled = true
        module.onSimulate(turn(rig))
        assertEquals(listOf(player.uniqueId), module.riders(rig.pony))
        body.removalCancelled = false
        module.onSimulate(turn(rig))
        assertTrue(body.riders.isEmpty() && module.riders(rig.pony).isEmpty())
        assertEquals(listOf("mount", "dismount"), rig.emitted)
    }

    @Test
    fun `a rejected seat retries failed rollback after passenger admission`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val body = rig.bodyOf as Mount
        body.allowRemoval = false
        body.afterSeating = { rig.mayManage = false }
        assertEquals(RideReasons.CANCELLED, module.mount(rig.pony, player))
        assertEquals(listOf(player), body.riders)
        assertTrue(rig.emitted.isEmpty())
        rig.mayManage = true
        module.steer(player, RideInput(forward = 1.0))
        body.allowRemoval = true
        module.onSimulate(turn(rig))
        assertTrue(body.riders.isEmpty() && module.riders(rig.pony).isEmpty())
        assertEquals(Vector(), body.velocityNow)
        assertTrue(rig.emitted.isEmpty())
    }

    @Test
    fun `a rejected passenger cannot suppress the last admitted riders dismount`() {
        val rig = rig()
        rig.backend.bones[MODEL] = setOf("seat#rider", "seat#pillion")
        val module = module(rig)
        val driver = rig.server.addPlayer()
        val passenger = rig.server.addPlayer()
        val body = rig.bodyOf as Mount
        assertNull(module.mount(rig.pony, driver))
        body.allowRemoval = false
        body.afterSeating = { rig.mayManage = false }
        assertEquals(RideReasons.CANCELLED, module.mount(rig.pony, passenger))
        body.riders.remove(driver)
        module.dismounted(
            org.bukkit.event.entity
                .EntityDismountEvent(driver, body),
        )
        assertEquals(listOf("mount", "dismount"), rig.emitted)
        assertNull(module.driver(rig.pony))
        body.allowRemoval = true
        module.onSimulate(turn(rig))
        assertTrue(body.riders.isEmpty())
        assertEquals(listOf("mount", "dismount"), rig.emitted)
    }

    @Test
    fun `failed ejection cannot reenable steering before the passenger leaves`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val body = rig.bodyOf as Mount
        assertNull(module.mount(rig.pony, player))
        body.allowRemoval = false
        module.dismount(rig.pony)
        assertEquals(listOf(player.uniqueId), module.riders(rig.pony))
        module.steer(player, RideInput(forward = 1.0))
        body.allowRemoval = true
        module.onSimulate(turn(rig))
        assertTrue(body.riders.isEmpty())
        assertEquals(Vector(), body.velocityNow)
        assertEquals(listOf("mount", "dismount"), rig.emitted)
    }

    @Test
    fun `a character reselected during mount cannot take the seat`() {
        val rig = rig()
        val sessions = RiderSessions(rig)
        val module = RidingModule(sessions, MockBukkit.createMockPlugin())
        rig.server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun mount(event: AnimalMountEvent) {
                    if (event.animal == rig.pony) sessions.switch(event.player.uniqueId)
                }
            },
            MockBukkit.createMockPlugin(),
        )
        assertEquals(RideReasons.CANCELLED, module.mount(rig.pony, rig.server.addPlayer()))
        assertTrue(checkNotNull(rig.bodyOf).passengers.isEmpty())
    }

    @Test
    fun `reselecting a character discards queued steering before the next turn`() {
        val rig = rig()
        val sessions = RiderSessions(rig)
        val module = RidingModule(sessions, MockBukkit.createMockPlugin())
        val player = rig.server.addPlayer()
        assertNull(module.mount(rig.pony, player))
        module.steer(player, RideInput(forward = 1.0))
        sessions.switch(player.uniqueId)
        module.onSimulate(turn(rig))
        assertNull(module.driver(rig.pony))
        assertTrue(checkNotNull(rig.bodyOf).passengers.isEmpty())
        assertEquals(Vector(), (rig.bodyOf as Mount).velocityNow)
        assertNull(module.mount(rig.pony, player))
        module.onSimulate(turn(rig))
        assertEquals(Vector(), (rig.bodyOf as Mount).velocityNow)
    }

    @Test
    fun `losing ride access in the movement policy prevents the final step`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertNull(module.mount(rig.pony, player))
        module.steer(player, RideInput(forward = 1.0, sprint = true))
        rig.policy =
            RegionPolicy { _, _, _ ->
                rig.mayManage = false
                true
            }
        module.onSimulate(turn(rig))
        assertNull(module.driver(rig.pony))
        assertEquals(Vector(), (rig.bodyOf as Mount).velocityNow)
        assertEquals(1.0, module.stamina(rig.pony))
    }

    @Test
    fun `a passenger loses their seat on a switch without ejecting the driver`() {
        val rig = rig()
        val driver = rig.server.addPlayer()
        val passenger = rig.server.addPlayer()
        rig.backend.bones[MODEL] = setOf("seat#rider", "seat#pillion")
        val sessions = RiderSessions(rig)
        val module = RidingModule(sessions, MockBukkit.createMockPlugin())
        assertNull(module.mount(rig.pony, driver))
        assertNull(module.mount(rig.pony, passenger))
        sessions.switch(passenger.uniqueId)
        module.onSimulate(turn(rig))
        assertEquals(listOf(driver.uniqueId), module.riders(rig.pony))
        assertEquals(listOf(driver), checkNotNull(rig.bodyOf).passengers)
    }

    @Test
    fun `revoked ride access prevents abilities and new steering immediately`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        rig.traits = mapOf("dash" to TraitSpec("dash", 0.1, true, 50.0, 5))
        rig.pony.traits = setOf("dash")
        assertNull(module.mount(rig.pony, player))
        rig.mayManage = false
        assertFalse(module.activate(rig.pony, player))
        assertNull(module.driver(rig.pony))
        assertEquals(1.0, module.stamina(rig.pony))
        rig.mayManage = true
        assertNull(module.mount(rig.pony, player))
        rig.mayManage = false
        module.steer(player, RideInput(forward = 1.0))
        assertNull(module.driver(rig.pony))
        assertEquals(listOf("mount", "dismount", "mount", "dismount"), rig.emitted)
    }

    @Test
    fun `revoking riding inside the mount event prevents seating and hitching`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        rig.server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun mount(event: AnimalMountEvent) {
                    if (event.animal == rig.pony) rig.pony.profile = AnimalProfile("quiet")
                }
            },
            MockBukkit.createMockPlugin(),
        )
        assertEquals(RideReasons.CANCELLED, module.mount(rig.pony, player))
        assertEquals(RideReasons.NOT_RIDEABLE, module.check(rig.pony, player))
        assertTrue(checkNotNull(rig.bodyOf).passengers.isEmpty())
        assertTrue(module.riders(rig.pony).isEmpty())
        rig.enabledIds = setOf("harness")
        val cart = StorageMinecartMock(rig.server, UUID(2, 2))
        assertFalse(module.hitch(rig.pony, cart, 1.0))
        assertTrue(rig.emitted.isEmpty())
    }

    @Test
    fun `a flight needs entry and flight permission at its next position`() {
        val rig = rig(RidingSpec(controllers = mapOf("air" to "flying")))
        val module = module(rig)
        val player = rig.server.addPlayer()
        val body = rig.bodyOf as Mount
        val checked = mutableListOf<ProfileAction>()
        var denied: ProfileAction? = ProfileAction.ENTER
        rig.policy =
            RegionPolicy { profile, action, at ->
                assertEquals(rig.pony.profile, profile)
                assertTrue(at.y > body.location.y)
                checked += action
                action != denied
            }
        assertNull(module.mount(rig.pony, player))
        module.steer(player, RideInput(forward = 1.0, jump = true))
        module.onSimulate(turn(rig))
        assertEquals(Vector(), body.velocityNow)
        assertEquals(listOf(ProfileAction.ENTER), checked)
        denied = ProfileAction.FLIGHT
        module.onSimulate(turn(rig))
        assertEquals(Vector(), body.velocityNow)
        assertEquals(ProfileAction.FLIGHT, checked.last())
        denied = null
        module.onSimulate(turn(rig))
        assertTrue(body.velocityNow.y > 0)
    }

    @Test
    @Tag("R-RIDE-03")
    fun `removing riding on reload ends an active ride once`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertNull(module.mount(rig.pony, player))
        module.steer(player, RideInput(forward = 1.0))
        rig.riding = null
        repeat(2) { module.onSimulate(turn(rig)) }
        assertNull(module.driver(rig.pony))
        assertTrue(checkNotNull(rig.bodyOf).passengers.isEmpty())
        assertEquals(listOf("mount", "dismount"), rig.emitted)
    }

    @Test
    @Tag("R-RIDE-11")
    fun `removing the mount releases the cart even without a riding turn`() {
        val rig = rig()
        val module = module(rig)
        module.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        val start = rig.server.addPlayer().location
        val first = Mount(rig, UUID(9, 9)).also { it.teleport(start) }
        rig.bodyOf = first
        rig.enabledIds = setOf("harness")
        val cart = StorageMinecartMock(rig.server, UUID(2, 2)).also { it.teleport(start) }
        assertTrue(module.hitch(rig.pony, cart, 1.0))
        val other = Pony(UUID(3, 3))
        rig.bodyOf = Mount(rig, other.id).also { it.teleport(start) }
        assertFalse(module.hitch(other, cart, 1.0))
        rig.server.pluginManager.callEvent(EntityRemoveFromWorldEvent(first, first.world))
        assertTrue(module.hitch(other, cart, 1.0))
        module.onDisable()
    }
}

class RidingModuleTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
    }

    @Test
    @Tag("R-RIDE-08")
    fun `a flying mount takes off glides and lands when permission is lost`() {
        val rig = rig(RidingSpec(controllers = mapOf("air" to "flying", "water" to "swimming")))
        val module = module(rig)
        val player = rig.server.addPlayer()
        val body = rig.bodyOf as Mount
        assertNull(module.mount(rig.pony, player))
        module.steer(player, RideInput(forward = 1.0, jump = true))
        module.onSimulate(turn(rig))
        assertTrue(body.velocityNow.y > 0)
        assertTrue(module.stamina(rig.pony) < 1.0)
        body.grounded = false
        module.steer(player, RideInput.NONE)
        module.onSimulate(turn(rig))
        assertTrue(body.velocityNow.y < 0 && body.velocityNow.z > 0)
        rig.guard = Guard(mutableSetOf(ProtectionFlags.FLY))
        module.steer(player, RideInput(forward = 1.0, jump = true))
        module.onSimulate(turn(rig))
        assertTrue(body.velocityNow.y < 0)
        assertEquals(0.0, body.velocityNow.z)
        body.wet = true
        module.onSimulate(turn(rig))
        assertEquals("swimming", module.controllerOf(rig.pony))
        assertTrue(body.velocityNow.y > 0)
    }

    @Test
    @Tag("R-RIDE-03")
    fun `a player with the right, the trust and a saddle sits on the animal`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertNull(module.mount(rig.pony, player))
        assertEquals(player.uniqueId, module.driver(rig.pony))
        assertEquals(listOf(player.uniqueId), module.riders(rig.pony))
        assertEquals(listOf("mount"), rig.emitted)
        assertEquals(1.0, module.stamina(rig.pony))
        assertEquals(RideReasons.FULL, module.check(rig.pony, rig.server.addPlayer("second")))
    }

    @Test
    @Tag("R-RIDE-03")
    fun `each missing condition keeps the player off`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        rig.wornIds = emptyList()
        assertEquals(RideReasons.NO_SADDLE, module.mount(rig.pony, player))
        rig.wornIds = listOf("saddle")
        rig.trust = 10.0
        assertEquals(RideReasons.NO_TRUST, module.mount(rig.pony, player))
        rig.trust = 80.0
        rig.mayManage = false
        assertEquals(RideReasons.NOT_ALLOWED, module.mount(rig.pony, player))
        rig.mayManage = true
        rig.riding = null
        assertEquals(RideReasons.NOT_RIDEABLE, module.mount(rig.pony, player))
        assertTrue(rig.emitted.isEmpty())
    }

    @Test
    @Tag("R-RIDE-03")
    fun `another plugin may cancel the mount`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        rig.server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun mount(event: AnimalMountEvent) {
                    event.isCancelled = true
                }
            },
            MockBukkit.createMockPlugin("Blocker"),
        )
        assertEquals(RideReasons.CANCELLED, module.mount(rig.pony, player))
    }

    @Test
    @Tag("R-RIDE-06")
    fun `a model with two seats takes two riders and the first is the driver`() {
        val rig = rig()
        rig.backend.bones[MODEL] = setOf("seat#rider", "seat#pillion")
        val module = module(rig)
        val first = rig.server.addPlayer("first")
        val second = rig.server.addPlayer("second")
        assertNull(module.mount(rig.pony, first))
        assertNull(module.mount(rig.pony, second))
        assertEquals(listOf(first.uniqueId, second.uniqueId), module.riders(rig.pony))
        assertEquals(first.uniqueId, module.driver(rig.pony))
        assertEquals(listOf("mount"), rig.emitted)
        module.dismounted(
            org.bukkit.event.entity
                .EntityDismountEvent(first, rig.bodyOf!!),
        )
        assertEquals(second.uniqueId, module.driver(rig.pony))
        module.dismount(rig.pony)
        assertNull(module.driver(rig.pony))
        assertEquals(listOf("mount", "dismount"), rig.emitted)
    }

    @Test
    @Tag("R-RIDE-01")
    fun `an empty hand on the animal mounts it, a sneaking player or a full hand does not`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertFalse(module.onInteract(rig.pony, player, ItemStack(Material.WHEAT)))
        player.isSneaking = true
        assertFalse(module.onInteract(rig.pony, player, ItemStack(Material.AIR)))
        player.isSneaking = false
        assertTrue(module.onInteract(rig.pony, player, ItemStack(Material.AIR)))
        assertEquals(player.uniqueId, module.driver(rig.pony))
        assertTrue(module.onInteract(rig.pony, rig.server.addPlayer("late"), ItemStack(Material.AIR)))
        rig.riding = null
        assertFalse(module.onInteract(rig.pony, player, ItemStack(Material.AIR)))
    }

    @Test
    @Tag("R-RIDE-01")
    fun `the input steers the mount, it speeds up and jumps`() {
        val rig = rig(RidingSpec(requires = setOf("saddle"), gaits = RidingSpec.DEFAULT_GAITS))
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.mount(rig.pony, player)
        val body = rig.bodyOf as Mount
        module.onSimulate(turn(rig))
        assertEquals(0.0, body.velocityNow.x, 1e-9)
        module.steer(player, RideInput(forward = 1.0, jump = true))
        module.onSimulate(turn(rig))
        assertEquals(0.02, body.velocityNow.z, 1e-9)
        assertEquals(0.2, body.velocityNow.y, 1e-9)
        module.steer(player, RideInput(forward = 1.0, strafe = 1.0))
        repeat(20) { module.onSimulate(turn(rig)) }
        assertTrue(hypot(body.velocityNow.x, body.velocityNow.z) <= 0.2 * 0.7 + 1e-9)
        assertEquals(-120.0, body.yawNow.toDouble(), 1e-3)
        module.onSimulate(
            SimulationTurn(
                dev.roxandi.manimals.modules.shared
                    .Pony(UUID(7, 7)),
                Lod.FULL,
                1,
            ),
        )
    }

    @Test
    @Tag("R-RIDE-04")
    fun `S-12 a long gallop wears the stamina down and the animal falls back to a walk`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.mount(rig.pony, player)
        val body = rig.bodyOf as Mount
        module.steer(player, RideInput(forward = 1.0, sprint = true))
        repeat(110) { module.onSimulate(turn(rig)) }
        assertTrue(module.stamina(rig.pony) < 0.2)
        assertEquals(0.08, hypot(body.velocityNow.x, body.velocityNow.z), 1e-9)
        module.steer(player, RideInput.NONE)
        repeat(100) { module.onSimulate(turn(rig)) }
        assertTrue(module.stamina(rig.pony) > 0.5)
    }

    @Test
    @Tag("R-RIDE-07")
    fun `only an inherited active trait fires and remounting keeps its cost and cooldown`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val horse = rig.pony
        rig.traits = mapOf("dash" to TraitSpec("dash", 0.1, true, 50.0, 5))
        module.mount(horse, player)
        assertFalse(module.activate(horse, player))
        horse.traits = setOf("dash")
        assertFalse(module.activate(horse, rig.server.addPlayer("other")))
        val swap = PlayerSwapHandItemsEvent(player, ItemStack(Material.AIR), ItemStack(Material.AIR))
        module.swap(swap)
        assertTrue(swap.isCancelled)
        assertEquals(0.5, module.stamina(horse))
        module.dismount(horse)
        module.mount(horse, player)
        assertTrue(module.activate(horse, player))
        assertEquals(1, rig.emitted.count { it == "ability" })
        repeat(5) { module.onSimulate(turn(rig)) }
        assertTrue(module.activate(horse, player))
        repeat(5) { module.onSimulate(turn(rig)) }
        assertTrue(module.activate(horse, player))
        assertEquals(2, rig.emitted.count { it == "ability" })
        val before = module.stamina(horse)
        module.fed(horse)
        assertTrue(module.stamina(horse) > before)
        module.dismount(horse)
        repeat(200) { module.onSimulate(turn(rig)) }
        assertEquals(1.0, module.stamina(horse))
    }

    @Test
    @Tag("R-RIDE-09")
    fun `forgetting an animal or turning the module off lets go of every ride`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.mount(rig.pony, player)
        module.onForget(rig.pony)
        assertNull(module.driver(rig.pony))
        module.mount(rig.pony, player)
        module.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        module.onDisable()
        assertEquals(emptyList<UUID>(), module.riders(rig.pony))
    }

    @Test
    @Tag("R-RIDE-01")
    fun `the keys of the client become what the rider asks for`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.mount(rig.pony, player)
        val keys =
            object : Input {
                override fun isForward() = true

                override fun isBackward() = false

                override fun isLeft() = false

                override fun isRight() = true

                override fun isJump() = true

                override fun isSneak() = false

                override fun isSprint() = true
            }
        module.input(
            org.bukkit.event.player
                .PlayerInputEvent(player, keys),
        )
        val body = rig.bodyOf as Mount
        module.onSimulate(turn(rig))
        assertEquals(0.02, hypot(body.velocityNow.x, body.velocityNow.z), 1e-9)
        assertEquals(6.0, body.yawNow.toDouble(), 1e-3)
        assertEquals(4.8, Math.toDegrees(kotlin.math.atan2(-body.velocityNow.x, body.velocityNow.z)), 1e-6)
        val layout = mapOf("jump" to "LEFT", "gallop" to "BACKWARD")
        val default = InputMapper.map(player, keys, layout)
        assertFalse(default.jump || default.sprint)
        module.layout(player, "RIGHT", "FORWARD")
        val custom = InputMapper.map(player, keys, layout)
        assertTrue(custom.jump && custom.sprint)
        module.layout(player, null, null)
        assertEquals(default, InputMapper.map(player, keys, layout))
    }

    @Test
    @Tag("R-RIDE-06")
    fun `leaving a mount that is not ridden changes nothing`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.dismounted(
            org.bukkit.event.entity
                .EntityDismountEvent(player, rig.bodyOf!!),
        )
        module.dismount(rig.pony)
        module.mount(rig.pony, player)
        module.dismounted(
            org.bukkit.event.entity
                .EntityDismountEvent(rig.server.addPlayer("other"), rig.bodyOf!!),
        )
        assertEquals(listOf(player.uniqueId), module.riders(rig.pony))
        module.dismount(rig.pony)
        assertEquals(listOf("mount", "dismount"), rig.emitted)
    }

    @Test
    @Tag("R-RIDE-03")
    fun `a young animal is too small to ride unless its stage says it may be ridden`() {
        val rig = rig()
        rig.stages =
            listOf(
                dev.roxandi.manimals.api
                    .StageSpec("baby", null, null, 0.5, 100, null),
                dev.roxandi.manimals.api
                    .StageSpec("adult", null, null, 1.0, null, null),
                dev.roxandi.manimals.api
                    .StageSpec("old", null, null, 1.0, null, true),
            )
        val module = module(rig)
        val player = rig.server.addPlayer()
        val baby =
            dev.roxandi.manimals.modules.shared
                .Pony(rig.pony.id, "baby")
        val old =
            dev.roxandi.manimals.modules.shared
                .Pony(rig.pony.id, "old")
        val unaged =
            dev.roxandi.manimals.modules.shared
                .Pony(rig.pony.id, null)
        assertEquals(RideReasons.TOO_YOUNG, module.check(baby, player))
        assertNull(module.check(old, player))
        assertNull(module.check(unaged, player))
        assertEquals(1.0, module.stamina(baby))
        assertEquals(emptyList<UUID>(), module.riders(baby))
        assertNull(module.driver(baby))
    }

    @Test
    @Tag("R-RIDE-03")
    fun `without a body there is nothing to sit on and a gene sets the top speed and the stamina`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        rig.bodyOf = null
        assertEquals(RideReasons.NOT_RIDEABLE, module.mount(rig.pony, player))
        module.onSimulate(turn(rig))
        rig.bodyOf = Mount(rig, rig.pony.id)
        val fast =
            object : Animal {
                override val id = rig.pony.id
                override val species = HORSE
                override val stage = "adult"
                override val genes =
                    mapOf(
                        "speed" to
                            Gene
                                .Number(0.4),
                        "stamina" to
                            Gene
                                .Number(10.0),
                    )
            }
        assertNull(module.mount(fast, player))
        module.steer(player, RideInput(forward = 1.0))
        repeat(40) { module.onSimulate(SimulationTurn(fast, Lod.FULL, 1)) }
        val body = rig.bodyOf as Mount
        assertEquals(0.4 * 0.7, hypot(body.velocityNow.x, body.velocityNow.z), 1e-9)
        module.steer(player, RideInput(forward = -1.0))
        repeat(40) { module.onSimulate(SimulationTurn(fast, Lod.FULL, 1)) }
        assertEquals(0.4 * 0.4 * 0.5, hypot(body.velocityNow.x, body.velocityNow.z), 1e-9)
    }

    @Test
    @Tag("R-RIDE-02")
    fun `the chain picks the controller from the event first, then the animal, the situation and the species`() {
        val rig =
            rig(
                RidingSpec(
                    requires = setOf("saddle"),
                    controllers =
                        mapOf(
                            "harness" to "pull",
                            "default" to "slow",
                        ),
                ),
            )
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.mount(rig.pony, player)
        module.onSimulate(turn(rig))
        assertEquals("slow", module.controllerOf(rig.pony))
        rig.pony.breed = "shire"
        rig.breeds = mapOf("shire" to CompiledBreed("shire", null, emptyMap(), controller = "heavy"))
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals("heavy", module.controllerOf(rig.pony))
        rig.enabledIds = setOf("harness")
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals("pull", module.controllerOf(rig.pony))
        rig.traits = mapOf("swift" to TraitSpec("swift", 1.0, controller = "fast"))
        rig.pony.traits = setOf("swift")
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals("fast", module.controllerOf(rig.pony))
        rig.enabledIds = setOf("harness", "controller:own")
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals("own", module.controllerOf(rig.pony))
        rig.server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler
                fun resolve(event: ControllerResolveEvent) {
                    event.controller = "addon"
                }
            },
            MockBukkit.createMockPlugin("Addon"),
        )
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals("addon", module.controllerOf(rig.pony))
    }

    @Test
    @Tag("R-RIDE-02")
    fun `air and water mappings override the global movement class`() {
        val rig = rig(RidingSpec(controllers = mapOf("air" to "glide", "water" to "float")))
        rig.movement = dev.roxandi.manimals.api.MovementClass.HOVER
        val module = module(rig)
        module.register("hover", dev.roxandi.manimals.modules.riding.domain.GroundController)
        module.mount(rig.pony, rig.server.addPlayer())
        val body = rig.bodyOf as Mount
        module.onSimulate(turn(rig))
        assertEquals("hover", module.controllerOf(rig.pony))
        body.grounded = false
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals("glide", module.controllerOf(rig.pony))
        body.wet = true
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals("float", module.controllerOf(rig.pony))
    }

    @Test
    @Tag("R-RIDE-02")
    fun `a controller that is added replaces the ground one, a decorator wraps it, and an unknown id falls back`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.mount(rig.pony, player)
        val body = rig.bodyOf as Mount
        module.steer(player, RideInput(forward = 1.0))
        module.register("ground") { state, _, _ -> state.copy(speed = 0.5) }
        module.decorate("ground", priority = 2) { inner ->
            MovementController { s, i, c ->
                inner.step(s, i, c).let {
                    it.copy(
                        speed =
                            it.speed * 2,
                    )
                }
            }
        }
        module.decorate("ground", priority = 1) { inner ->
            MovementController { s, i, c ->
                inner.step(s, i, c).let {
                    it.copy(
                        speed =
                            it.speed + 0.1,
                    )
                }
            }
        }
        module.onSimulate(turn(rig))
        assertEquals(1.2, hypot(body.velocityNow.x, body.velocityNow.z), 1e-9)
        module.register("ground", dev.roxandi.manimals.modules.riding.domain.GroundController)
        module.decorate("elsewhere") { it }
    }

    @Test
    @Tag("R-RIDE-11")
    fun `hitching requires a nearby cart and a valid stack weight`() {
        val rig = rig()
        val module = module(rig)
        val body = rig.bodyOf as Mount
        val start = rig.server.addPlayer().location
        body.teleport(start)
        rig.enabledIds = setOf("harness")
        val cart = StorageMinecartMock(rig.server, UUID(2, 2))
        cart.teleport(start.clone().add(7.0, 0.0, 0.0))
        assertFalse(module.hitch(rig.pony, cart, 1.0))
        cart.teleport(start)
        for (invalid in listOf(-1.0, Double.NaN)) {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
                module.hitch(rig.pony, cart, invalid)
            }
        }
        assertTrue(module.hitch(rig.pony, cart, 0.0))
        assertTrue(module.hitch(rig.pony, null, 0.0))
        rig.bodyOf = null
        assertFalse(module.hitch(rig.pony, cart, 1.0))
    }

    @Test
    @Tag("R-RIDE-11")
    fun `a cart has one mount and is released on harness removal or unload`() {
        val rig = rig()
        val links = Trailers(rig.server)
        val body = rig.bodyOf as Mount
        val start = rig.server.addPlayer().location
        body.teleport(start)
        val cart = StorageMinecartMock(rig.server, UUID(2, 2))
        cart.teleport(start)
        val other = UUID(3, 3)
        assertTrue(links.attach(body.uniqueId, body, cart, 1.0))
        assertFalse(links.attach(other, body, cart, 1.0))
        assertEquals(0.0, links.pull(body.uniqueId, body, true, 0.2))
        rig.server.registerEntity(cart)
        assertTrue(links.attach(other, body, cart, 1.0))
        assertTrue(links.attach(other, body, cart, 2.0))
        assertEquals(0.0, links.pull(other, body, true, 0.2))
        assertEquals(0.0, links.pull(other, body, false, 0.2))
        assertTrue(links.attach(body.uniqueId, body, cart, 1.0))
    }

    @Test
    @Tag("R-RIDE-02")
    fun `aquatic and amphibious mounts use swimming in water`() {
        val rig = rig()
        val module = module(rig)
        val body = rig.bodyOf as Mount
        rig.movement = dev.roxandi.manimals.api.MovementClass.WATER
        module.mount(rig.pony, rig.server.addPlayer())
        module.onSimulate(turn(rig))
        assertEquals("swimming", module.controllerOf(rig.pony))
        rig.movement = dev.roxandi.manimals.api.MovementClass.AMPHIBIOUS
        body.wet = true
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals("swimming", module.controllerOf(rig.pony))
        body.wet = false
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals("ground", module.controllerOf(rig.pony))
    }

    @Test
    @Tag("R-RIDE-11")
    fun `a cart follows with live cargo weight and disconnects across regions`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val body = rig.bodyOf as Mount
        body.teleport(player.location)
        val cart = StorageMinecartMock(rig.server, UUID(2, 2))
        rig.server.registerEntity(cart)
        cart.teleport(player.location.clone().add(0.0, 0.0, -3.0))
        cart.inventory.setItem(0, ItemStack(Material.STONE, 32))
        assertFalse(module.hitch(rig.pony, cart, 2.0))
        rig.enabledIds = setOf("harness")
        assertTrue(module.hitch(rig.pony, cart, 2.0))
        module.mount(rig.pony, player)
        module.steer(player, RideInput(forward = 1.0))
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals(0.07, body.velocityNow.length(), 1e-9)
        assertTrue(cart.velocity.z > 0.0)
        cart.inventory.clear()
        repeat(20) { module.onSimulate(turn(rig)) }
        assertEquals(0.14, body.velocityNow.length(), 1e-9)
        rig.local = false
        module.onSimulate(turn(rig))
        rig.local = true
        cart.velocity = Vector()
        module.onSimulate(turn(rig))
        assertEquals(Vector(), cart.velocity)
    }

    @Test
    @Tag("R-RIDE-11")
    fun `a harness with a load pulls slower than one without`() {
        val rig = rig()
        rig.enabledIds = setOf("harness")
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.mount(rig.pony, player)
        val body = rig.bodyOf as Mount
        module.steer(player, RideInput(forward = 1.0))
        repeat(30) { module.onSimulate(turn(rig)) }
        val free = hypot(body.velocityNow.x, body.velocityNow.z)
        assertEquals("harness", module.controllerOf(rig.pony))
        module.setLoad(rig.pony, 3.0)
        repeat(60) { module.onSimulate(turn(rig)) }
        val loaded = hypot(body.velocityNow.x, body.velocityNow.z)
        assertEquals(0.2 * 0.7, free, 1e-9)
        assertEquals(0.2 * 0.7 * 0.25, loaded, 1e-9)
    }

    @Test
    @Tag("R-RIDE-02")
    fun `a leashed animal that can be ridden walks after its holder and stops near`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        val body = rig.bodyOf as Mount
        body.teleport(player.location.clone().add(0.0, 0.0, -10.0))
        module.onSimulate(turn(rig))
        assertNull(module.controllerOf(rig.pony))
        body.holder = player
        repeat(30) { module.onSimulate(turn(rig)) }
        assertEquals("leash", module.controllerOf(rig.pony))
        assertTrue(body.velocityNow.z > 0.0)
        body.teleport(player.location)
        repeat(30) { module.onSimulate(turn(rig)) }
        assertEquals(0.0, hypot(body.velocityNow.x, body.velocityNow.z), 1e-9)
        body.holder = rig.bodyOf
        module.onSimulate(turn(rig))
        assertNull(module.controllerOf(rig.pony))
        body.holder = player
        rig.riding = null
        module.onSimulate(turn(rig))
        assertNull(module.controllerOf(rig.pony))
    }

    @Test
    @Tag("R-BRG-04")
    fun `a region that denies riding keeps the player off and throws the rider out`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertNull(module.mount(rig.pony, player))
        module.dismount(rig.pony)
        val guard = Guard(mutableSetOf(ProtectionFlags.RIDE))
        rig.guard = guard
        assertEquals(RideReasons.REGION, module.mount(rig.pony, player))
        guard.denied.clear()
        assertNull(module.mount(rig.pony, player))
        guard.denied.add(ProtectionFlags.RIDE)
        module.onSimulate(turn(rig))
        assertTrue(module.riders(rig.pony).isEmpty())
        assertEquals(listOf("mount", "dismount", "mount", "dismount"), rig.emitted)
    }

    @Test
    @Tag("R-BRG-04")
    fun `a species may ask for one more flag, and no provider allows everything`() {
        val rig = rig(RidingSpec(requires = setOf("saddle"), requireFlag = ProtectionFlags.FLY))
        val module = module(rig)
        val player = rig.server.addPlayer()
        assertNull(module.check(rig.pony, player))
        val guard = Guard(mutableSetOf(ProtectionFlags.FLY))
        rig.guard = guard
        assertEquals(RideReasons.REGION, module.check(rig.pony, player))
        guard.denied.clear()
        assertNull(module.check(rig.pony, player))
    }

    @Test
    @Tag("R-RIDE-10")
    fun `damage throws the rider off only when the species says so`() {
        val rig = rig(RidingSpec(requires = setOf("saddle"), dismountOnDamage = true))
        val module = module(rig)
        val player = rig.server.addPlayer()
        val hit = {
            EntityDamageEvent(
                rig.bodyOf!!,
                EntityDamageEvent.DamageCause.FALL,
                DamageSource.builder(DamageType.FALL).build(),
                1.0,
            )
        }
        module.hurt(hit())
        module.mount(rig.pony, player)
        module.hurt(hit())
        assertTrue(module.riders(rig.pony).isEmpty())

        rig.riding = RidingSpec(requires = setOf("saddle"))
        module.mount(rig.pony, player)
        module.hurt(hit())
        assertEquals(listOf(player.uniqueId), module.riders(rig.pony))
    }
}
