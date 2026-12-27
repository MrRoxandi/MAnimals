package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.CharacterIdentity
import dev.roxandi.manimals.api.CompanionEntry
import dev.roxandi.manimals.api.CompanionRead
import dev.roxandi.manimals.api.Companions
import dev.roxandi.manimals.api.Identities
import dev.roxandi.manimals.api.IdentityProvider
import dev.roxandi.manimals.core.db.PetRow
import java.util.UUID
import java.util.concurrent.CompletionStage
import java.util.concurrent.atomic.AtomicReference

internal class CoreIdentities(
    private val ledger: CompanionLedger,
    private val pets: Companions,
) : Identities {
    private class Registration(
        val provider: IdentityProvider? = null,
    )

    private val registration = AtomicReference(Registration())

    val hasProvider: Boolean get() = registration.get().provider != null

    override fun register(provider: IdentityProvider): AutoCloseable {
        val before = registration.get()
        val installed = Registration(provider)
        check(!ledger.closed && before.provider == null && registration.compareAndSet(before, installed))
        return AutoCloseable { registration.compareAndSet(installed, Registration()) }
    }

    fun close() {
        registration.set(Registration())
    }

    override fun session(account: UUID): Session = Session(account)

    inner class Session(
        override val account: UUID,
    ) : ActorSession {
        private val source = registration.get()
        private val identity = lookup()
        val character get() = identity?.character
        val denied get() = source.provider != null && identity == null

        private fun lookup(): CharacterIdentity? = runCatching { source.provider?.current(account) }.getOrNull()

        override fun current(): Boolean = !ledger.closed && source === registration.get() && lookup() == identity

        override fun allows(animal: UUID): Boolean = checkScope(animal, null)

        override fun allows(entry: CompanionEntry): Boolean {
            val row = ledger.pending[entry.id]?.next ?: ledger.rows[entry.id]
            return entry.owner == account && row?.owner == account && row.revision == entry.revision && allows(entry.id)
        }

        override fun allows(
            animal: UUID,
            right: String,
        ): Boolean = checkScope(animal, right)

        private fun checkScope(
            id: UUID,
            right: String?,
        ): Boolean {
            if (!ledger.ready || !current()) return false
            // Until commit, neither side of a transfer may borrow the other's authority.
            val prior = ledger.rows[id]
            val next = ledger.pending[id]?.next
            return permits(prior, right) && permits(next, right)
        }

        private fun permits(
            row: PetRow?,
            right: String?,
        ): Boolean {
            val bound = row?.character ?: return true
            val actor = identity
            val provider = source.provider
            return when {
                actor == null || provider == null -> false
                account == row.owner -> actor.character == bound
                right == null -> false
                else -> runCatching { provider.custody(actor, bound, row.id, right) }.getOrDefault(false)
            }
        }

        override fun companions(): CompletionStage<CompanionRead> =
            pets.getOwned(account).thenApply { read ->
                if (read !is CompanionRead.Ready || !current()) {
                    CompanionRead.Unavailable
                } else {
                    CompanionRead.Ready(read.entries.filter(::allows))
                }
            }
    }
}
