package dev.roxandi.manimals.core.scheduler

import com.github.shynixn.mccoroutine.bukkit.asyncDispatcher
import com.github.shynixn.mccoroutine.bukkit.launch
import kotlinx.coroutines.Job
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.plugin.Plugin
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The scheduler of a Paper server. Entity and region work goes to the main thread; [runAsync] leaves it. The Folia
 * scheduler, with its separate region threads, replaces this one when the plugin supports Folia.
 */
public class PaperScheduler(
    private val plugin: Plugin,
    private val jobs: Job? = null,
) : AnimalScheduler {
    private val active get() = plugin.isEnabled && jobs?.isActive != false

    public override fun owns(entity: Entity): Boolean = Bukkit.isPrimaryThread()

    public override fun forEachLoaded(visit: (Entity) -> Unit) {
        check(Bukkit.isPrimaryThread()) { "Loaded entities must be visited on the Paper server thread" }
        plugin.server.worlds.forEach { world -> world.entities.forEach(visit) }
    }

    public override fun runOnEntity(
        entity: Entity,
        task: () -> Unit,
    ) {
        // Already in the thread of every entity: a task of its own would only add a queue entry per animal per tick.
        if (!Bukkit.isPrimaryThread()) {
            runOnMain(task)
        } else if (active) {
            task()
        }
    }

    public override fun runOnEntityLater(
        entity: Entity,
        delay: Long,
        task: () -> Unit,
    ) {
        if (active) Bukkit.getScheduler().runTaskLater(plugin, guarded(task), delay)
    }

    public override fun runAtRegion(
        location: Location,
        task: () -> Unit,
    ) {
        runOnMain(task)
    }

    public override fun runAsync(task: () -> Unit) {
        if (active) {
            plugin.launch(plugin.asyncDispatcher + (jobs ?: EmptyCoroutineContext)) { task() }
        }
    }

    public override fun runGlobal(task: () -> Unit) {
        runOnMain(task)
    }

    public override fun runGlobalRepeating(
        period: Long,
        task: () -> Unit,
    ) {
        if (active) Bukkit.getScheduler().runTaskTimer(plugin, guarded(task), period, period)
    }

    private fun runOnMain(task: () -> Unit) {
        // A decision may come back after the plugin was stopped.
        if (active) Bukkit.getScheduler().runTask(plugin, guarded(task))
    }

    private fun guarded(task: () -> Unit) = Runnable { if (active) task() }
}
