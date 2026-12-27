package dev.roxandi.manimals.api

import java.util.UUID

/** Result of a presentation check. Only [READY] and [VANILLA] allow a new body. */
public enum class ModelStatus {
    READY,
    VANILLA,
    INVALID_SPECIES_OR_BREED,
    BACKEND_UNAVAILABLE,
    MISSING_MODEL,
    MISSING_TEXTURES,
    PACK_UNCONFIGURED,
    UNKNOWN,
    PENDING,
    DECLINED,
    FAILED,
    STALE,
    ;

    /** Whether presentation allows this body for the viewer. */
    public val available: Boolean get() = this == READY || this == VANILLA
}

/** Current presentation evidence. Checks are advisory; the spawner rechecks on the destination thread. */
public interface ModelReadiness {
    /** UUID of the combined client pack, or null until configured. */
    public val packId: UUID?

    /** Client evidence only. Safe from any thread. */
    public fun pack(viewer: UUID): ModelStatus

    /** Check the starting stage and all possible natural colours on the destination thread. */
    public fun check(
        species: NamespacedId,
        breed: String?,
        viewer: UUID,
    ): ModelStatus

    /** Check this animal's selected stage, variant and skin on its owning thread. */
    public fun check(
        animal: Animal,
        viewer: UUID,
    ): ModelStatus
}
