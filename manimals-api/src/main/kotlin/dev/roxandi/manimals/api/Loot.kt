package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef

/**
 * The reasons an animal dies (R-HLTH-04), as they are saved on it and as a `drops:` entry of a species names them
 * with `causes:`. A cause outside this list, such as one an addon adds, keeps its own name.
 */
public object DeathCauses {
    public const val STARVATION: String = "starvation"
    public const val DEHYDRATION: String = "dehydration"
    public const val OLD_AGE: String = "old_age"
    public const val PREDATOR: String = "predator"
    public const val PLAYER: String = "player"
    public const val ENVIRONMENT: String = "environment"
    public const val OTHER: String = "other"

    /** The death of an illness, such as `disease:flu`. */
    public fun disease(id: String): String = "disease:$id"
}

/** One line of the `drops:` table of a species (R-HLTH-05). */
public data class DropSpec(
    /** The item that may drop. */
    public val item: ItemRef,
    /** How many are rolled, both ends included; a diseased carcass scales it by [DropTable.diseasedMult]. */
    public val amount: IntRange = 1..1,
    /** The share of a healthy animal that drops it; a thinner animal drops it less often (R-HLTH-05). */
    public val chance: Double = 1.0,
    /** The causes it drops for; empty for every cause. */
    public val causes: Set<String> = emptySet(),
)

/** The `drops:` section of a species; a server without a loot plugin always gets it. */
public data class DropTable(
    public val entries: List<DropSpec> = emptyList(),
    /** The share of the amount a carcass that died of a disease gives (R-HLTH-05), 1 when the species does not say. */
    public val diseasedMult: Double = 1.0,
)
