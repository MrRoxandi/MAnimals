package dev.roxandi.manimals.modules.riding

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalMountEvent
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideReasons
import dev.roxandi.manimals.api.RidingSpec
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.StageSpec
import dev.roxandi.manimals.modules.shared.HORSE
import dev.roxandi.manimals.modules.shared.MODEL
import dev.roxandi.manimals.modules.shared.ModuleRig
import dev.roxandi.manimals.modules.shared.Pony
import org.bukkit.Input
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDismountEvent
import org.bukkit.event.player.PlayerInputEvent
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

    override fun addPassenger(passenger: Entity): Boolean = riders.add(passenger)

    override fun getPassengers(): MutableList<Entity> = riders

    override fun eject(): Boolean = riders.isNotEmpty().also { riders.clear() }

    override fun isOnGround(): Boolean = true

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

class RidingModuleTest {
    @AfterEach
    fun stop() {
        MockBukkit.unmock()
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
    fun `a long gallop wears the stamina down and the animal falls back to a trot`() {
        val rig = rig()
        val module = module(rig)
        val player = rig.server.addPlayer()
        module.mount(rig.pony, player)
        val body = rig.bodyOf as Mount
        module.steer(player, RideInput(forward = 1.0, sprint = true))
        repeat(150) { module.onSimulate(turn(rig)) }
        assertTrue(module.stamina(rig.pony) < 0.2)
        assertTrue(hypot(body.velocityNow.x, body.velocityNow.z) <= 0.2 * 0.7 + 1e-9)
        module.steer(player, RideInput.NONE)
        repeat(100) { module.onSimulate(turn(rig)) }
        assertTrue(module.stamina(rig.pony) > 0.5)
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
}
