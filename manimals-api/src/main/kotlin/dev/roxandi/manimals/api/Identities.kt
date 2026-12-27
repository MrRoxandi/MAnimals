package dev.roxandi.manimals.api

import java.util.UUID
import java.util.concurrent.CompletionStage

/** Stable, globally unique character ID and a fresh session ID for every login or character selection. */
public data class CharacterIdentity(
    public val character: UUID,
    public val session: UUID,
)

/** Optional RP integration. Use thread-safe in-memory lookups only; do not access the world or block. */
public fun interface IdentityProvider {
    /** Return null while unavailable or unauthorized. Never reuse a session after switching away and back. */
    public fun current(account: UUID): CharacterIdentity?

    /** Allow another account's character to exercise an existing access grant. Never conveys title. */
    public fun custody(
        actor: CharacterIdentity,
        ownerCharacter: UUID,
        animal: UUID,
        right: String,
    ): Boolean = false
}

/** Companion identity service. Capture a session on the player thread before starting a delayed action. */
public interface Identities {
    /** Opt new grants and stray adoptions into character ownership. Close on disable. Only one provider at a time. */
    public fun register(provider: IdentityProvider): AutoCloseable

    /** A point-in-time account and character selection, including an unavailable selection. */
    public fun session(account: UUID): ActorSession
}

/** Additional actor checks. Always check the Bukkit player session, permissions, ownership and revision too. */
public interface ActorSession {
    public val account: UUID

    /** The provider registration and selection still match. This alone grants no rights. */
    public fun current(): Boolean

    /** Current session and, for character-bound animals, the owning account and character. */
    public fun allows(animal: UUID): Boolean

    /** Also verify that this companion still belongs to the account at the displayed lifecycle revision. */
    public fun allows(entry: CompanionEntry): Boolean

    /** As above, also permitting provider-approved custody. The ordinary access right is still required. */
    public fun allows(
        animal: UUID,
        right: String,
    ): Boolean

    /** Filtered account collection. Recheck current() and allows(entry) on delivery and before each action. */
    public fun companions(): CompletionStage<CompanionRead>
}
