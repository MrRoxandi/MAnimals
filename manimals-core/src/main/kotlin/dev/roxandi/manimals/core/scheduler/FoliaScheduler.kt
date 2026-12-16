package dev.roxandi.manimals.core.scheduler

import kotlinx.coroutines.Job
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.plugin.Plugin

// Paper exposes the scheduler API too. Only Folia has the regionized server implementation.
internal val regionized: Boolean =
    try {
        val loader = AnimalScheduler::class.java.classLoader
        Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false, loader)
        true
    } catch (_: ClassNotFoundException) {
        false
    }

internal class FoliaScheduler(
    private val plugin: Plugin,
    private val jobs: Job,
) : AnimalScheduler {
    private val server = plugin.server
    private val active get() = jobs.isActive && plugin.isEnabled

    override fun runOnEntity(
        entity: Entity,
        task: () -> Unit,
    ) {
        if (!active) return
        if (server.isOwnedByCurrentRegion(entity)) task() else runOnEntityLater(entity, 1, task)
    }

    override fun runOnEntityLater(
        entity: Entity,
        delay: Long,
        task: () -> Unit,
    ) {
        // A retired body must never run its pending work on a replacement with the same UUID.
        if (active) entity.scheduler.execute(plugin, guarded(task), null, delay.coerceAtLeast(1))
    }

    override fun runAtRegion(
        location: Location,
        task: () -> Unit,
    ) {
        if (active) server.regionScheduler.execute(plugin, location, guarded(task))
    }

    override fun runAsync(task: () -> Unit) {
        if (active) server.asyncScheduler.runNow(plugin) { if (active) task() }
    }

    override fun runGlobal(task: () -> Unit) {
        if (active) server.globalRegionScheduler.execute(plugin, guarded(task))
    }

    override fun runGlobalRepeating(
        period: Long,
        task: () -> Unit,
    ) {
        if (!active) return
        server.globalRegionScheduler.runAtFixedRate(
            plugin,
            { scheduled -> if (active) task() else scheduled.cancel() },
            period,
            period,
        )
    }

    private fun guarded(task: () -> Unit) = Runnable { if (active) task() }
}
