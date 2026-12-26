package truffles

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalAddon
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalProfileChanged
import dev.roxandi.manimals.api.BehaviorState
import dev.roxandi.manimals.api.BehaviorStateType
import dev.roxandi.manimals.api.BehaviorStatus
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.ControllerResolveEvent
import dev.roxandi.manimals.api.MovementController
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.RideContext
import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideState
import dev.roxandi.manimals.api.Riding
import org.bukkit.entity.Mob
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin

private const val FLYING = "flying"

class TrufflesModule(
    private val riding: Riding,
    private val plugin: Plugin,
    private val findTruffle: (Animal, Mob) -> Boolean,
) : AnimalModule,
    BehaviorStateType,
    Listener {
    override val id = NamespacedId.of("truffles", "hunting")
    override val requires = setOf(NamespacedId.of("riding"))
    override val parameterChoices = mapOf("trait" to setOf("sniffer", "war_flight"))

    override fun onLoad(registries: Registries) {
        registries.behaviorStates.register(this)
    }

    override fun create(params: Map<String, String>): BehaviorState =
        object : BehaviorState {
            override fun onTick(
                animal: Animal,
                body: Mob,
            ): BehaviorStatus {
                val trait = params["trait"]
                if (trait != null && trait !in animal.traits) return BehaviorStatus.FAILED
                return if (findTruffle(animal, body)) BehaviorStatus.DONE else BehaviorStatus.FAILED
            }
        }

    override fun onEnable(snapshot: ContentSnapshot) {
        // Only embedded hosts opt into the service-wide decorator; it has no removal handle.
        if (plugin !is AnimalAddon) riding.decorate(FLYING, decorator = ::WarFlightController)
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onDisable() {
        HandlerList.unregisterAll(this)
    }

    @EventHandler
    fun changed(event: AnimalProfileChanged) {
        if (event.previous.allows(id.value) != event.current.allows(id.value)) {
            plugin.logger.fine("Truffle hunting for ${event.id}: ${event.current.allows(id.value)}")
        }
    }

    @EventHandler
    fun resolve(event: ControllerResolveEvent) {
        if (event.controller != null || event.situation != "air" || event.player == null) return
        if (event.animal.profile.allows(id.value) && "war_flight" in event.animal.traits) event.controller = FLYING
    }
}

class WarFlightController(
    private val delegate: MovementController,
) : MovementController {
    override fun step(
        state: RideState,
        input: RideInput,
        context: RideContext,
    ): RideState {
        val steering = if (input.sprint && !context.landing) input.copy(strafe = 0.0) else input
        return delegate.step(state, steering, context)
    }
}
