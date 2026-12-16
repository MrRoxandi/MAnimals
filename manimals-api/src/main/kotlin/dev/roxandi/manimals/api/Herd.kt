package dev.roxandi.manimals.api

/** Decisions for a connected group of animals of one species. */
public interface Herd {
    public fun leader(adults: Collection<Animal>): Animal?

    public fun defends(
        animal: Animal,
        threshold: Double,
    ): Boolean
}
