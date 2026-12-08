package dev.roxandi.manimals.core.scheduler

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.plugin.Plugin

/**
 * The scheduler of a Paper server. Entity and region work goes to the main thread; [runAsync] leaves it. The Folia
 * scheduler, with its separate region threads, replaces this one when the plugin supports Folia.
 */
public class PaperScheduler(
    private val plugin: Plugin,
) : AnimalScheduler {
    public override fun runOnEntity(
        entity: Entity,
        task: () -> Unit,
    ) {
        runOnMain(task)
    }

    public override fun runAtRegion(
        location: Location,
        task: () -> Unit,
    ) {
        runOnMain(task)
    }

    public override fun runAsync(task: () -> Unit) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, Runnable(task))
    }

    public override fun runGlobal(task: () -> Unit) {
        runOnMain(task)
    }

    private fun runOnMain(task: () -> Unit) {
        Bukkit.getScheduler().runTask(plugin, Runnable(task))
    }
}
