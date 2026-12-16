package dev.roxandi.manimals.core.scheduler

import kotlinx.coroutines.Job
import org.bukkit.Location
import org.bukkit.World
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

    override val independentRegions = true

    override fun owns(entity: Entity): Boolean = server.isOwnedByCurrentRegion(entity)

    override fun forEachLoaded(visit: (Entity) -> Unit) {
        if (!active) return
        // Only snapshot coordinates at enable. Chunks can unload or change owners before the first region tick.
        for (world in server.worlds) {
            for (chunk in world.loadedChunks) {
                val x = chunk.x
                val z = chunk.z
                server.regionScheduler.execute(plugin, world, x, z, guarded { recover(world, x, z, visit) })
            }
        }
    }

    private fun recover(
        world: World,
        x: Int,
        z: Int,
        visit: (Entity) -> Unit,
    ) {
        if (!world.isChunkLoaded(x, z)) return
        val current = world.getChunkAt(x, z)
        if (!current.isEntitiesLoaded) return
        current.entities.forEach { entity ->
            runOnEntity(entity) { if (entity.isValid) visit(entity) }
        }
    }

    override fun runOnEntity(
        entity: Entity,
        task: () -> Unit,
    ) {
        if (!active) return
        if (owns(entity)) task() else runOnEntityLater(entity, 1, task)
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
