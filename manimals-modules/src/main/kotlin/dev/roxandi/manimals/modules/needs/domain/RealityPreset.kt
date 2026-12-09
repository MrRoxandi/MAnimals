package dev.roxandi.manimals.modules.needs.domain

/**
 * The multipliers of one realism preset (R-PRE-01). A preset changes nothing but these numbers: the content of the
 * species stays the same, so a preset applies to every explicit `decay` of a template, a species, a breed and a world.
 */
public data class RealityPreset(
    /** The id of the preset, such as `light`. */
    public val id: String,
    /** Multiplies every need decay (R-NEED-01). */
    public val decay: Double = 1.0,
    /** Multiplies the damage of starvation and dehydration (R-NEED-03, R-NEED-04). */
    public val damage: Double = 1.0,
    /** Multiplies the chance of a disease (R-HLTH-01); unused until the health module (P3-05). */
    public val disease: Double = 1.0,
) {
    public companion object {
        /** The preset of R-PRE-01 that is in use when `config.yml` says nothing. */
        public const val DEFAULT: String = "medium"
    }
}
