package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalAddon
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.BehaviorState
import dev.roxandi.manimals.api.BehaviorStateType
import dev.roxandi.manimals.api.BehaviorStatus
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.ModuleOrigin
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.registry.CoreRegistries
import dev.roxandi.manimals.core.registry.SimpleRegistry
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.server.PluginDisableEvent
import org.bukkit.event.server.PluginEnableEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.util.concurrent.atomic.AtomicBoolean

/** Paper has loaded all server plugins by the time the host starts enabling. */
internal class ExternalModules(
    private val core: MAnimalsCore,
) : Listener {
    private val loaded = linkedMapOf<NamespacedId, ExternalModule>()

    fun collect(plugins: Array<Plugin>) {
        val builtins = core.modules.all().mapTo(mutableSetOf()) { it.id.value }
        val pending = externalModules(builtins, plugins)
        while (pending.isNotEmpty()) {
            val ready = pending.values.filter { item -> item.requires.none { it in pending } }
            if (ready.isEmpty()) break
            for (module in ready) {
                pending.remove(module.id)
                module.owner.attempt("loading ${module.id}") {
                    val missing = module.requires.filter { it !in loaded && core.modules.get(it) == null }
                    require(missing.isEmpty()) { "Missing dependencies: $missing" }
                    module.stateType?.let { core.registries.behaviorStates.register(it) }
                    core.modules.register(module)
                    loaded[module.id] = module
                }
            }
        }
        pending.forEach { (id, item) -> item.owner.logger.warning("Skipping $id: cyclic module dependencies") }
        core.modules.loaded(core.modules.all() + loaded.values)
    }

    @EventHandler
    fun enabled(event: PluginEnableEvent) {
        if (event.plugin is AnimalAddon) startReady()
    }

    fun startReady() {
        for (item in loaded.values) {
            if (item.owner.isEnabled && item.requires.none { loaded[it]?.active == false }) {
                item.enable(checkNotNull(core.snapshot()))
            }
        }
    }

    @EventHandler
    fun disabled(event: PluginDisableEvent) {
        val stopped = mutableSetOf<NamespacedId>()
        for ((id, item) in loaded) {
            if (item.owner === event.plugin || item.requires.any { it in stopped }) stopped += id
        }
        stopped.toList().asReversed().forEach { loaded.getValue(it).onDisable() }
    }

    fun close() {
        loaded.values
            .toList()
            .asReversed()
            .forEach { it.onDisable() }
        loaded.clear()
    }
}

@Suppress("TooGenericExceptionCaught")
internal inline fun <T> Plugin.attempt(
    action: String,
    warned: AtomicBoolean? = null,
    run: () -> T,
): T? =
    try {
        run()
    } catch (failure: Throwable) {
        if (failure is VirtualMachineError) throw failure
        if (warned?.getAndSet(true) != true) logger.warning("$name ${pluginMeta.version}: $action failed: $failure")
        null
    }

internal class ExternalModule(
    val owner: Plugin,
    private val delegate: AnimalModule,
) : AnimalModule {
    @Volatile
    var active = false
        private set
    private var started = false
    private val warned = AtomicBoolean()
    override val id = delegate.id
    override val requires = java.util.Set.copyOf(delegate.requires)
    override val origin =
        ModuleOrigin(owner.name, owner.pluginMeta.version, id.value, requires.map { it.value }.toSet())

    init {
        require(id.namespace !in setOf("manimals", "minecraft")) { "Reserved module id $id" }
        require(delegate.replaces.isEmpty()) { "External module $id cannot replace modules" }
    }

    override fun onReload(snapshot: ContentSnapshot) {
        warned.set(false)
        dispatch { delegate.onReload(snapshot) }
    }

    override fun onSimulate(turn: SimulationTurn) {
        dispatch { delegate.onSimulate(turn) }
    }

    override fun onInteract(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ) = dispatch { delegate.onInteract(animal, player, item) } ?: false

    override fun onMaterialize(animal: Animal) {
        dispatch { delegate.onMaterialize(animal) }
    }

    override fun onCheckpoint(animal: Animal) {
        dispatch { delegate.onCheckpoint(animal) }
    }

    override fun onDematerialize(animal: Animal) {
        dispatch { delegate.onDematerialize(animal) }
    }

    override fun onRetire(animal: Animal) {
        dispatch { delegate.onRetire(animal) }
    }

    override fun onForget(animal: Animal) {
        dispatch { delegate.onForget(animal) }
    }

    val stateType: BehaviorStateType? by lazy {
        // Stage only this module's state. A failed hook cannot leave global types or decorators behind.
        val states = SimpleRegistry<BehaviorStateType>("external behavior state")
        val frozen = CoreRegistries().apply { freeze() }
        val isolated =
            object : Registries by frozen {
                override val behaviorStates = states
            }
        try {
            delegate.onLoad(isolated)
        } finally {
            states.freeze()
        }
        val types = states.all()
        if (types.isEmpty()) return@lazy null
        val type = types.single()
        require(type.id == id) { "State ${type.id} must match module $id" }
        object : BehaviorStateType {
            override val id = this@ExternalModule.id
            override val parameterChoices =
                java.util.Map.copyOf(
                    type.parameterChoices.mapValues { (_, options) -> java.util.Set.copyOf(options) },
                )

            override fun create(params: Map<String, String>): BehaviorState {
                var state = dispatch { type.create(params) }
                return object : BehaviorState {
                    override fun onEnter(
                        animal: Animal,
                        body: Mob,
                    ) {
                        if (dispatch { state?.onEnter(animal, body) } == null) state = null
                    }

                    override fun onTick(
                        animal: Animal,
                        body: Mob,
                    ) = dispatch { state?.onTick(animal, body) } ?: BehaviorStatus.FAILED

                    override fun onExit(
                        animal: Animal,
                        body: Mob,
                    ) {
                        dispatch { state?.onExit(animal, body) }
                    }
                }
            }
        }
    }

    fun enable(snapshot: ContentSnapshot) {
        if (started) return
        started = true
        active = true
        if (owner.attempt("enabling $id") { delegate.onEnable(snapshot) } == null) onDisable()
    }

    override fun onDisable() {
        if (!active) return
        active = false
        owner.attempt("disabling $id") { delegate.onDisable() }
    }

    private inline fun <T> dispatch(block: () -> T): T? =
        if (active && owner.isEnabled) owner.attempt(id.value, warned, block) else null
}
