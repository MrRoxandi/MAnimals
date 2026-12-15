package dev.roxandi.manimals.api

import java.util.UUID

/** The parents of an animal as the pedigree knows them; a null side is unknown (R-GEN-03). */
public data class Parents(
    public val sire: UUID?,
    public val dam: UUID?,
)

/** The kinds of entries of a life journal. */
public enum class JournalKind {
    BIRTH,
    DEATH,
    DISEASE,
    CURE,
    OFFSPRING,
    NOTE,
}

/** One event of the life of an animal, in game ticks. */
public data class JournalEntry(
    public val tick: Long,
    public val kind: JournalKind,
    public val detail: String,
)

/**
 * The stored pedigree and life journal (P3-03). Writes are queued to the database writer and never block the caller;
 * reads see everything written before them. A plugin without a database gets no service.
 */
public interface Pedigree {
    /** The sire and dam recorded for [id], or null when the animal has no recorded parents. */
    public fun parents(id: UUID): Parents?

    /** The known ancestors of [id] within [generations] levels (1 is the parents); [id] itself is not included. */
    public fun ancestors(
        id: UUID,
        generations: Int,
    ): Map<UUID, Parents>

    /**
     * Wright's coefficient of inbreeding of a child of [sire] and [dam] over [generations] generations
     * (R-GEN-03): 0 for unrelated or unknown parents. A negative [generations] asks for only what is stored, at most
     * [MAX_GENERATIONS].
     */
    public fun inbreeding(
        sire: UUID?,
        dam: UUID?,
        generations: Int = DEFAULT_GENERATIONS,
    ): Double

    /**
     * Records the parents of [child] and its birth in the journal, and adds the newborn to the parents' journals.
     * The writes are queued.
     */
    public fun birth(
        child: UUID,
        sire: UUID?,
        dam: UUID?,
        species: NamespacedId,
        breed: String?,
        tick: Long,
        detail: String = "",
    )

    /** Adds an entry to the life journal of [animal]. The write is queued. */
    public fun note(
        animal: UUID,
        tick: Long,
        kind: JournalKind,
        detail: String = "",
    )

    /** The journal of [animal], oldest first, at most [limit] latest entries. */
    public fun journal(
        animal: UUID,
        limit: Int = DEFAULT_JOURNAL_LIMIT,
    ): List<JournalEntry>

    public companion object {
        /** `genetics.inbreeding_depth` of R-GEN-03. */
        public const val DEFAULT_GENERATIONS: Int = 5

        public const val DEFAULT_JOURNAL_LIMIT: Int = 50

        /** The most generations the inbreeding lookup follows, whatever the config asks. */
        public const val MAX_GENERATIONS: Int = 32
    }
}
