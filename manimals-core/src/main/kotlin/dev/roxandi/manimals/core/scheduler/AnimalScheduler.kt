package dev.roxandi.manimals.core.scheduler

import org.bukkit.Location
import org.bukkit.entity.Entity

/**
 * Runs work where the server expects it. Nothing in the plugin touches the world outside these methods, so the
 * scheduler is the only place that knows about the server's threads.
 */
public interface AnimalScheduler {
    /** Regionized servers drive animation on each model's own entity clock. */
    public val independentRegions: Boolean get() = false

    /** Still usable during shutdown, after normal scheduling has stopped. */
    public fun owns(entity: Entity): Boolean = true

    /** Recover bodies already present at enable, delivering each on its owner. */
    public fun forEachLoaded(visit: (Entity) -> Unit): Unit = Unit

    /**
     * Runs [task] in the context of [entity], the only place its world may change. A scheduler runs it at once when
     * the caller is already in that context, so a tick that owns its animals pays no task per animal.
     */
    public fun runOnEntity(
        entity: Entity,
        task: () -> Unit,
    )

    /** Runs [task] in the context of [entity] after [delay] ticks, if the server still runs then. */
    public fun runOnEntityLater(
        entity: Entity,
        delay: Long,
        task: () -> Unit,
    )

    /** Runs [task] in the context of the region of [location]. */
    public fun runAtRegion(
        location: Location,
        task: () -> Unit,
    )

    /** Runs [task] away from the server thread; [task] must not touch the world. */
    public fun runAsync(task: () -> Unit)

    /** Runs [task] on the global server thread. */
    public fun runGlobal(task: () -> Unit)

    /** Runs [task] on the global server thread every [period] ticks until the plugin stops. */
    public fun runGlobalRepeating(
        period: Long,
        task: () -> Unit,
    )
}
