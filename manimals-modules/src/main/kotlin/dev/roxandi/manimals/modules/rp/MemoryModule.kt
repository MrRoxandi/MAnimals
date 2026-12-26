package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalMemory
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.providers.ModelTracker
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.modules.rp.domain.Memories
import dev.roxandi.manimals.modules.rp.domain.scar
import dev.roxandi.manimals.modules.settings
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.WeakHashMap

internal interface GestureCooldown {
    fun gesture(
        animal: Animal,
        player: UUID,
        action: (() -> Boolean)?,
        cooldown: Long,
        affection: Boolean,
    ): Boolean
}

/** Per-animal memory and permanent marks, independent of ownership. */
@Suppress("TooManyFunctions", "ReturnCount")
public class MemoryModule(
    private val services: MAnimals,
    private val plugin: Plugin,
    private val scarsEnabled: Boolean = true,
) : AnimalModule,
    AnimalMemory,
    GestureCooldown,
    Listener {
    private val drawn =
        java.util.Collections.newSetFromMap(
            java.util.Collections.synchronizedMap(WeakHashMap<ModelTracker, Boolean>()),
        )
    override val id = MemoryData.id
    private val control get() = services.control()

    @Volatile internal var settings = RpRules()

    override fun onLoad(registries: Registries) {
        registries.moduleData.register(MemoryData)
    }

    override fun onEnable(snapshot: ContentSnapshot) {
        onReload(snapshot)
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onReload(snapshot: ContentSnapshot) {
        settings = RpRules(snapshot.settings(plugin.dataFolder.toPath()), plugin.logger::warning)
    }

    override fun onDisable() = HandlerList.unregisterAll(this as Listener)

    private fun read(animal: Animal): Memories? =
        try {
            if (control.allows(animal, "rp-memory")) control.readData(animal, MemoryData) ?: Memories() else null
        } catch (_: IllegalArgumentException) {
            null
        }

    override fun attitude(
        animal: Animal,
        player: UUID,
    ): Double = read(animal)?.scores?.get(player) ?: 0.0

    override fun scars(animal: Animal): Set<String> =
        if (scarsEnabled && control.allows(animal, "scars")) read(animal)?.scars.orEmpty().toSet() else emptySet()

    override fun fed(
        animal: Animal,
        player: UUID,
    ) {
        val data = read(animal) ?: return
        data.change(player, settings.feeding, settings.limit)
        control.writeData(animal, MemoryData, data)
    }

    override fun care(
        animal: Animal,
        player: UUID,
        action: () -> Boolean,
    ): Boolean = gesture(animal, player, action, settings.cooldown, affection = true)

    override fun gesture(
        animal: Animal,
        player: UUID,
        action: (() -> Boolean)?,
        cooldown: Long,
        affection: Boolean,
    ): Boolean {
        val data = read(animal) ?: return false
        // The animal's clock survives a server restart, unlike the server tick counter.
        if (!data.reserve(player, animal.livedTicks, cooldown)) return false
        if (action != null && !action()) {
            data.until.remove(player)
            return false
        }
        // A real hand feed can already have changed the animal's attitude.
        val latest = read(animal) ?: return false
        latest.until.values.removeIf { it <= animal.livedTicks }
        latest.until[player] = animal.livedTicks + cooldown
        if (affection) latest.change(player, settings.affection, settings.limit)
        return control.writeData(animal, MemoryData, latest)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public fun damaged(event: EntityDamageEvent) {
        if (event.finalDamage <= 0) return
        val animal = services.animals().get(event.entity) ?: return
        hurt(animal, (event.damageSource.causingEntity as? Player)?.uniqueId, event.finalDamage)
    }

    internal fun hurt(
        animal: Animal,
        player: UUID?,
        damage: Double,
    ) {
        val data = read(animal) ?: return
        if (player != null) data.change(player, -settings.penalty, settings.limit)
        val random = SeededRandom(animal.id.leastSignificantBits xor services.gameTick())
        if (scarsEnabled && control.allows(animal, "scars") &&
            scar(damage, settings.minimum, settings.chance, random.nextDouble())
        ) {
            val available = marks(animal) - data.scars
            if (available.isNotEmpty()) {
                data.scars.add(available[random.nextInt(available.size)])
                control.tracker(animal)?.let(drawn::remove)
            }
        }
        control.writeData(animal, MemoryData, data)
    }

    private fun marks(animal: Animal): List<String> {
        val model = control.modelOf(animal) ?: return emptyList()
        return services
            .models()
            ?.listBones(model)
            .orEmpty()
            .filter { it.startsWith("scar#") }
            .sorted()
    }

    override fun onSimulate(turn: SimulationTurn) {
        val tracker = control.tracker(turn.animal) ?: return
        if (!drawn.add(tracker)) return
        val marks = marks(turn.animal)
        if (marks.isEmpty()) return
        val visible = scars(turn.animal)
        marks.forEach { services.models()?.setPartVisible(tracker, it, it in visible) }
    }
}
