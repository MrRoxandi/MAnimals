package dev.roxandi.manimals.modules.ownership

import dev.roxandi.manimals.api.OwnedAnimal
import java.util.UUID

/** Changes made while the join query is running take precedence over its snapshot. */
internal class OnlineAnimals {
    private val entries = linkedMapOf<UUID, OwnedAnimal>()
    private val removed = mutableSetOf<UUID>()
    private var ready = false

    @Synchronized
    fun loaded(snapshot: List<OwnedAnimal>) {
        for (row in snapshot) {
            if (row.id !in removed) {
                entries[row.id] = entries[row.id]?.copy(since = row.since) ?: row
            }
        }
        removed.clear()
        ready = true
    }

    @Synchronized
    fun put(
        entry: OwnedAnimal,
        newOwner: Boolean,
    ) {
        if (!ready && newOwner) removed += entry.id
        val since = if (newOwner) entry.since else entries[entry.id]?.since ?: entry.since
        entries[entry.id] = entry.copy(since = since)
    }

    @Synchronized
    fun remove(id: UUID) {
        if (!ready) removed += id
        entries.remove(id)
    }

    @Synchronized
    fun list(): List<OwnedAnimal> = if (ready) entries.values.sortedBy { it.since } else emptyList()

    @Synchronized
    fun count(): Int? = entries.size.takeIf { ready }
}
