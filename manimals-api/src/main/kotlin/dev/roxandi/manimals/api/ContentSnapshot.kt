package dev.roxandi.manimals.api

/**
 * Everything compiled from the content files, as one immutable value. A reload builds a new snapshot completely and
 * only then replaces the old one; a failed reload leaves the old snapshot in place.
 */
public interface ContentSnapshot {
    /** The number of the snapshot; the first published one is 1, and it only grows. */
    public val revision: Long

    /** Explicit main-hand routes compiled with this snapshot. */
    public val interactions: List<InteractionDefinition> get() = emptyList()
}
