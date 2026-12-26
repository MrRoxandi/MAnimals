package dev.roxandi.manimals.api

import org.bukkit.event.Event
import org.bukkit.event.HandlerList
import java.util.UUID

/** Observable navigation outcomes. Ordinary movement produces no event. */
public enum class PathResult {
    /** The goal's arrival condition is satisfied. */
    Reached,

    /** An obstruction or lack of progress triggered recovery. */
    Blocked,

    /** Waiting for a steering or search turn. */
    Deferred,

    /** The run has stopped. A new goal is required to try again. */
    NoPath,
}

/** Navigation transitions on the entity thread. [destination] is null if the anchor vanished. */
public class AnimalPathEvent(
    public val id: UUID,
    public val bodyId: UUID,
    public val result: PathResult,
    public val destination: Cell?,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Hard work limits shared by behavior goals, including unmounted carriers. */
public object NavigationLimits {
    /** Maximum active steering steps per server tick, shared by native bodies and carriers. */
    public const val STEPS: Int = 64

    /** New route searches per server tick. */
    public const val SEARCHES: Int = 8

    /** Grid expansions per search. */
    public const val NODES: Int = 48

    /** Distinct block reads per carrier probe. */
    public const val BLOCKS: Int = 512

    /** Population flock lookups and uncached herd elections per server tick. */
    public const val FLOCKS: Int = 16
}

/** Cumulative work counters since enable. [deferred] and [pending] include steering and search turns. */
public data class NavigationMetrics(
    public val searches: Long,
    public val deferred: Long,
    public val pending: Int,
    public val flockScans: Long,
    public val flockDeferred: Long,
)
