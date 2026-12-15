package dev.roxandi.manimals.modules.health.domain

import dev.roxandi.manimals.engine.random.RandomSource

internal fun oldAgeAt(
    lifespan: Long,
    window: Long,
    random: RandomSource,
): Long {
    val span = window.coerceAtMost(Long.MAX_VALUE - lifespan)
    return if (span > 0) lifespan + (random.nextDouble() * span).toLong().coerceIn(0, span - 1) + 1 else lifespan
}

internal fun immunity(
    base: Double,
    kinship: Double,
    penalty: Double,
): Double = (base * (1 - kinship * penalty)).coerceIn(0.0, 1.0)

internal fun diseaseRisk(
    base: Double,
    crowding: Double,
    dirt: Double,
    hunger: Double,
    season: Double,
    immunity: Double,
): Double = (base * crowding * dirt * hunger * season * (1 - immunity)).coerceIn(0.0, 1.0)

internal fun contagiousChance(
    distanceSquared: Double,
    radius: Double,
    chance: Double,
    immunity: Double,
): Double = if (distanceSquared > radius * radius) 0.0 else chance * (1 - immunity)

internal fun cureChance(
    chance: Double,
    veterinarian: Boolean,
    multiplier: Double,
): Double = if (veterinarian) (chance * multiplier).coerceIn(0.0, 1.0) else chance
