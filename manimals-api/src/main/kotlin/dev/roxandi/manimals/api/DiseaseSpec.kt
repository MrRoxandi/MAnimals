package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef

/** Per-species settings of a disease and its treatment. */
public data class DiseaseSpec(
    public val dailyRisk: Double = 0.0,
    public val risk: DiseaseRiskFactors = DiseaseRiskFactors(),
    public val contagion: ContagionSpec? = null,
    public val symptoms: DiseaseSymptoms? = null,
    public val cure: CureSpec? = null,
    public val immunity: Double = 0.0,
    public val immunityPenalty: Double = 0.0,
)

/** Multipliers applied at the configured thresholds when checking whether an animal gets sick. */
public data class DiseaseRiskFactors(
    public val crowdRadius: Double = 0.0,
    public val crowdLimit: Int = 0,
    public val crowding: Double = 1.0,
    public val dirtyAbove: Double = 1.0,
    public val dirt: Double = 1.0,
    public val hungryBelow: Double = 0.0,
    public val hunger: Double = 1.0,
    public val seasons: Map<String, Double> = emptyMap(),
)

/** The interval, spherical radius and base chance of contagious spread. */
public data class ContagionSpec(
    public val interval: Long,
    public val radius: Double,
    public val chance: Double,
)

/** Effect of a disease applied periodically while the animal is alive and loaded. */
public data class DiseaseSymptoms(
    public val interval: Long,
    public val damage: Double,
)

/** An item consumed on each treatment attempt and the base chance of success. */
public data class CureSpec(
    public val item: ItemRef,
    public val chance: Double,
    public val vetMultiplier: Double,
)
