package dev.roxandi.manimals.api

/** The value one animal has for one gene. */
public sealed interface Gene {
    /** A number gene, kept inside the bounds of the species gene (R-SPC-01). */
    public data class Number(
        public val value: Double,
    ) : Gene

    /** The two alleles of an allele gene; which one is seen follows the dominance order (R-GEN-02). */
    public data class Alleles(
        public val first: String,
        public val second: String,
    ) : Gene
}

/**
 * What a newborn gets from its two parents: its genes, the traits that fell to it and its character (R-GEN-01,
 * R-GEN-02, R-GEN-04, R-PERS-02). P3-04 gives the newborn a body.
 */
public data class Offspring(
    public val genes: Map<String, Gene>,
    public val traits: Set<String>,
    public val personality: Map<String, Double>,
)

/**
 * Crossing two animals into the data of a newborn (P3-02). The built-in `manimals:genetics` registers itself here; the
 * reproduction module asks it for the data and changes the animal it spawns.
 */
public interface Genetics : RegistryEntry {
    /**
     * The genes, traits and character of the newborn of [mother] and [father], rolled from [seed]. The species is the
     * one of [mother]; a pair of different species is a hybrid and is not crossed here (P3-04).
     */
    public fun offspring(
        mother: Animal,
        father: Animal,
        seed: Long,
    ): Offspring

    /** Crosses parents for a specified offspring species, which may be a hybrid. */
    public fun offspring(
        species: NamespacedId,
        mother: Animal,
        father: Animal,
        seed: Long,
    ): Offspring? = if (species == mother.species) offspring(mother, father, seed) else null
}
