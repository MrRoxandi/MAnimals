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
    public override fun runOnEntity(
        entity: Entity,
        task: () -> Unit,
    ) {
        // Already in the thread of every entity: a task of its own would only add a queue entry per animal per tick.
        if (Bukkit.isPrimaryThread()) task() else runOnMain(task)
    }

    public override fun runOnEntityLater(
        entity: Entity,
        delay: Long,
        task: () -> Unit,
    ) {
        Bukkit.getScheduler().runTaskLater(plugin, Runnable(task), delay)
    }

    public override fun runAtRegion(
        location: Location,
        task: () -> Unit,
    ) {
        runOnMain(task)
    }

    public override fun runAsync(task: () -> Unit) {
        if (plugin.isEnabled && jobs?.isActive != false) {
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
        Bukkit.getScheduler().runTaskTimer(plugin, Runnable(task), period, period)
    }

    private fun runOnMain(task: () -> Unit) {
        // A decision may come back after the plugin was stopped.
        if (plugin.isEnabled) Bukkit.getScheduler().runTask(plugin, Runnable(task))
    }
}
