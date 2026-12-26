package dev.roxandi.manimals.api

import java.util.UUID

/** The names of the commands that an owner gives an animal; the behavior receives them as `command{name}`. */
public object PetCommands {
    public const val FOLLOW: String = "follow"
    public const val STAY: String = "stay"
    public const val SIT: String = "sit"
    public const val HOME: String = "home"
    public const val GUARD: String = "guard"

    /** Every command in the order a list shows them. */
    public val ALL: List<String> = listOf(FOLLOW, STAY, SIT, HOME, GUARD)
}

/** Why a live pet command was not queued. */
public enum class PetCommandFailure { UNKNOWN, UNAVAILABLE, UNHANDLED, DENIED, LOW_TRUST, BUSY }

/** EXECUTED means the behavior took a transition or ran a reaction. Movement can still fail afterwards. */
public enum class PetCommandExecution { UNTRACKED, PENDING, EXECUTED, FAILED_STALE, FAILED_IGNORED, FAILED_ERROR }

/** Immediate admission decision from [Pet.submit]. An accepted request has a separate execution status. */
public sealed interface PetCommandResult {
    /** The command was refused for [reason] and no behavior event was queued. */
    public data class Rejected(
        public val reason: PetCommandFailure,
    ) : PetCommandResult

    /** Keep the ticket to read [execution] later, without blocking. Legacy providers may leave it UNTRACKED. */
    public open class Accepted(
        public val commandId: UUID,
    ) : PetCommandResult {
        public open val execution: PetCommandExecution get() = PetCommandExecution.UNTRACKED
    }
}

/** Commands to a tame animal. Call on the animal's thread. */
public interface Pet {
    /** Commands with a live handler and enough trust, before checking the caller's access. */
    public fun available(animal: Animal): Set<String>

    /** Commands [player] may request. Legacy providers may require a separate management check. */
    public fun available(
        animal: Animal,
        player: UUID,
    ): Set<String> = available(animal)

    /** True when queued. Use [submit] to distinguish admission from execution. */
    public fun command(
        animal: Animal,
        player: UUID,
        name: String,
    ): Boolean

    /** Requests one command. A rejection emits no event. */
    public fun submit(
        animal: Animal,
        player: UUID,
        name: String,
    ): PetCommandResult =
        if (command(animal, player, name)) {
            PetCommandResult.Accepted(UUID.randomUUID())
        } else {
            PetCommandResult.Rejected(PetCommandFailure.DENIED)
        }
}
