package truffles

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.BehaviorStateType
import dev.roxandi.manimals.api.BehaviorStatus
import dev.roxandi.manimals.api.ControllerResolveEvent
import dev.roxandi.manimals.api.MovementController
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.Registry
import dev.roxandi.manimals.api.RideContext
import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideState
import dev.roxandi.manimals.api.Riding
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TrufflesModuleTest {
    private val riding = mockk<Riding>()
    private val plugin = mockk<Plugin>(relaxed = true)
    private val module = TrufflesModule(riding, plugin) { animal, _ -> "sniffer" in animal.traits }

    @Test
    fun `a truffle search reports the host result to the behavior`() {
        val types = mockk<Registry<BehaviorStateType>>()
        val registries = mockk<Registries>()
        every { registries.behaviorStates } returns types
        val state = slot<BehaviorStateType>()
        every { types.register(capture(state), false) } returns Unit
        module.onLoad(registries)
        assertEquals(module.id, state.captured.id)
        val animal = mockk<Animal>()
        every { animal.traits } returnsMany listOf(setOf("sniffer"), emptySet())
        val hunt = state.captured.create(emptyMap())
        assertEquals(BehaviorStatus.DONE, hunt.onTick(animal, mockk()))
        assertEquals(BehaviorStatus.FAILED, hunt.onTick(animal, mockk()))
    }

    @Test
    fun `R-RIDE-02 only a ridden war mount in air gets the override`() {
        val animal = mockk<Animal>()
        val rider = mockk<Player>()
        every { animal.traits } returns setOf("war_flight")

        fun resolve(
            situation: String,
            player: Player? = rider,
            prior: String? = null,
        ) = ControllerResolveEvent(animal, player, situation, prior).also(module::resolve).controller

        assertEquals("flying", resolve("air"))
        assertEquals("hover", resolve("air", prior = "hover"))
        assertEquals(null, resolve("ground"))
        assertEquals(null, resolve("air", null))
        every { animal.traits } returns emptySet()
        assertEquals(null, resolve("air"))
    }

    @Test
    fun `R-RIDE-01 decoration holds heading on sprint but preserves landing`() {
        assertEquals("truffles:hunting", module.id.value)
        assertEquals(setOf(NamespacedId.of("riding")), module.requires)
        val wrapper = slot<(MovementController) -> MovementController>()
        every { riding.decorate("flying", 0, capture(wrapper)) } returns Unit
        module.onEnable(mockk())
        verify { plugin.server.pluginManager.registerEvents(module, plugin) }
        val controller = wrapper.captured(MovementController { state, input, _ -> state.copy(yaw = input.strafe) })
        val context = RideContext(0.3, emptyMap(), null, false, 0.1, 0.2, 5.0)
        val input = RideInput(strafe = 1.0, sprint = true)
        assertEquals(0.0, controller.step(RideState(), input, context).yaw)
        assertEquals(1.0, controller.step(RideState(), input.copy(sprint = false), context).yaw)
        assertEquals(1.0, controller.step(RideState(), input, context.copy(landing = true)).yaw)
        module.onDisable()
    }
}
