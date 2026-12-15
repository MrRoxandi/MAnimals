package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef

/** Reproduction settings for a species. Durations use game-clock ticks. */
public data class ReproductionSpec(
    public val minHunger: Double,
    public val gestation: Long,
    public val hungerMultiplier: Double,
    public val femaleCooldown: Long,
    public val maleCooldown: Long,
    public val seasons: Set<String>,
    public val incubation: IncubationSpec?,
    public val pairingItem: ItemRef?,
    public val castrationItem: ItemRef?,
    public val pairingRadius: Double,
    public val inbreedingPenalty: Double,
)

/** Settings of a fertile item laid by an egg-laying species. */
public data class IncubationSpec(
    public val duration: Long,
    public val coldLimit: Long,
    public val needsWarmth: Boolean,
    public val warmth: Set<ItemRef>,
    public val egg: ItemRef,
    public val clutch: Int,
    public val imprintRadius: Double,
    public val imprintTrust: Double,
)
