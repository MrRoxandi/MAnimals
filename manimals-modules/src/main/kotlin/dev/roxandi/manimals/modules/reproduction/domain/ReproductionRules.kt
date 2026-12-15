package dev.roxandi.manimals.modules.reproduction.domain

internal data class Mate(
    val female: Boolean,
    val adult: Boolean,
    val hunger: Double,
    val available: Boolean,
    val sterile: Boolean,
    val inSeason: Boolean,
) {
    fun eligible(minHunger: Double): Boolean = adult && hunger > minHunger && available && !sterile && inSeason
}

internal fun canConceive(
    first: Mate,
    second: Mate,
    minHunger: Double,
    permitted: Boolean,
): Boolean = permitted && first.female != second.female && first.eligible(minHunger) && second.eligible(minHunger)

internal fun fertility(
    chance: Double,
    kinship: Double,
    penalty: Double,
): Double = (chance * (1 - kinship * penalty)).coerceIn(0.0, 1.0)

internal data class Incubation(
    val progress: Long = 0,
    val cold: Long = 0,
) {
    fun advance(
        elapsed: Long,
        warm: Boolean,
        duration: Long,
        coldLimit: Long,
    ): Incubation =
        if (warm) {
            Incubation(progress + elapsed.coerceAtMost((duration - progress).coerceAtLeast(0)))
        } else {
            copy(cold = cold + elapsed.coerceAtMost((coldLimit - cold).coerceAtLeast(0)))
        }

    fun spoiled(limit: Long): Boolean = cold >= limit

    fun ready(duration: Long): Boolean = progress >= duration
}
