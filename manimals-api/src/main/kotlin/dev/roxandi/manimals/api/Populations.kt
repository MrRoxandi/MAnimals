package dev.roxandi.manimals.api

import java.util.UUID
import java.util.concurrent.CompletionStage

/** Result of one admission check or the last operation on an area. */
public enum class PopulationReason {
    READY,
    SPAWNED,
    UNKNOWN_AREA,
    UNAVAILABLE,
    NO_WORLD,
    NO_VIEWER,
    TOO_CLOSE,
    UNLOADED,
    UNSAFE,
    CONDITIONS,
    DENIED,
    BACKEND_UNAVAILABLE,
    MISSING_MODEL,
    VIEWER_UNCONFIRMED,
    AREA_FULL,
    WORLD_FULL,
    MODEL_LIMIT,
    COOLDOWN,
    OVER_BUDGET,
    REJECTED,
    PROTECTED,
    RETIRED,
}

/** A confirmed admission carries the stable individual ID. */
public class PopulationResult(
    public val reason: PopulationReason,
    public val id: UUID? = null,
)

/** Block coordinates of a safe standing point, with the feet at y. */
public class PopulationAnchor(
    public val world: String,
    public val name: String,
    public val x: Int,
    public val y: Int,
    public val z: Int,
)

/** Immutable scope counts. Dormant bodies continue to occupy slots. Times are game ticks. */
public class PopulationView(
    public val area: String,
    public val world: String,
    public val species: String,
    public val target: Int,
    public val maximum: Int,
    public val active: Int,
    public val dormant: Int,
    public val reserved: Int,
    public val worldOccupied: Int,
    public val worldMaximum: Int,
    /** Includes reserved and dormant model slots. */
    public val worldModels: Int,
    public val worldModelMaximum: Int,
    public val observers: Int,
    public val evaluatedAt: Long,
    public val nextAttempt: Long,
    public val reason: PopulationReason,
)

/** Running totals since enable, and the most recent budget observation. */
public class PopulationMetrics(
    public val admitted: Long,
    public val retired: Long,
    public val skipped: Long,
    public val pending: Int,
    public val degraded: Boolean,
    public val lastNanos: Long,
    public val simulationNanos: Long,
    public val backlog: Int,
)

/** Paper server-thread reads. Returned snapshots contain no world or entity handles. */
public interface Populations {
    /** Any thread. Request one admission within the normal tick budget. Never wait on the server thread. */
    public fun spawnPopulation(area: String): CompletionStage<PopulationResult>

    /** All configured scopes, one per area. */
    public fun list(): List<PopulationView>

    /** Last evaluation and current counts, or null for an unknown area. */
    public fun inspect(area: String): PopulationView?

    /** Read-only check. Does not reserve, roll a variant, load a chunk or send a spawn request. */
    public fun preview(area: String): PopulationReason

    /** The assigned roost, if this individual is still a member. Revalidate before navigating. */
    public fun anchor(id: UUID): PopulationAnchor?

    /** Active members of the admission group, including [id]. Empty for a dormant or unknown individual. */
    public fun flock(id: UUID): List<UUID>

    /** Current counters for diagnostics. */
    public fun metrics(): PopulationMetrics
}
