package dev.roxandi.manimals.api

import org.bukkit.event.Cancellable
import org.bukkit.event.Event
import org.bukkit.event.HandlerList
import java.util.UUID

/** Source of a new individual. Restoring an existing ID is never a spawn. */
public enum class SpawnCause { API, COMMAND, OFFSPRING, POPULATION, CONVERSION }

/** Why a request did not produce an animal. */
public enum class SpawnFailure { INVALID, VETO, DENIED, STALE, CANCELLED, ERROR }

/** Immutable request shared by the veto and the final observation. [id] is the proposed animal ID. */
public class AnimalSpawn(
    public val id: UUID,
    public val species: NamespacedId,
    public val profile: String,
    public val breed: String?,
    public val cause: SpawnCause,
    public val worldId: UUID,
    public val x: Double,
    public val y: Double,
    public val z: Double,
)

/** A veto point on the destination thread, before creating the body. */
public class AnimalSpawnRequest(
    public val spawn: AnimalSpawn,
) : Event(),
    Cancellable {
    private var veto = false

    override fun isCancelled(): Boolean = veto

    override fun setCancelled(cancel: Boolean) {
        veto = cancel
    }

    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** The server accepted a new body. Activation is reported by [AnimalMaterialized]. */
public class AnimalSpawned(
    public val spawn: AnimalSpawn,
    public val bodyId: UUID,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** A failed creation attempt on the destination thread. */
public class AnimalSpawnFailed(
    public val spawn: AnimalSpawn,
    public val reason: SpawnFailure,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** How a body became active. */
public enum class MaterializationCause { SPAWN, RESTORE, THAW }

/** How a body stopped participating in simulation. Only DEATH invokes [AnimalModule.onForget]. */
public enum class DematerializationCause { UNLOAD, REMOVE, FREEZE, DEATH, RETIRE, SHUTDOWN }

/** Source of a non-death removal. */
public enum class RetirementCause { EXPLICIT, }

/** Result of an explicit retirement. UNAVAILABLE includes stale bindings and unsupported implementations. */
public enum class RetirementResult { RETIRED, PROTECTED, UNAVAILABLE }

/** One active binding of a stable animal [id] to a world entity [bodyId]. */
public class AnimalMaterialized(
    public val id: UUID,
    public val bodyId: UUID,
    public val species: NamespacedId,
    public val profile: String,
    public val cause: MaterializationCause,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** The matching end of one active binding. A frozen body is already inactive. */
public class AnimalDematerialized(
    public val id: UUID,
    public val bodyId: UUID,
    public val species: NamespacedId,
    public val profile: String,
    public val cause: DematerializationCause,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Permanent removal of an ephemeral body without death, drops or a death journal entry. */
public class AnimalRetired(
    public val id: UUID,
    public val bodyId: UUID,
    public val species: NamespacedId,
    public val profile: String,
    public val cause: RetirementCause,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** A tracked [commandId] entered the inbox of animal [id]. [player] is null for direct provider submissions. */
public class AnimalCommandAccepted(
    public val id: UUID,
    public val commandId: UUID,
    public val name: String,
    public val player: UUID?,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Final behavior outcome for an accepted command, observed on the animal thread. */
public class AnimalCommandCompleted(
    public val id: UUID,
    public val commandId: UUID,
    public val name: String,
    public val player: UUID?,
    public val execution: PetCommandExecution,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    /** Bukkit event registration. */
    public companion object {
        private val HANDLERS = HandlerList()

        @JvmStatic public fun getHandlerList(): HandlerList = HANDLERS
    }
}
