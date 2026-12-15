package dev.roxandi.manimals.modules.skins.domain

import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.SkinReasons

/** The bones a model must keep for cosmetics and seats to work: `cos#`, `part#` and `seat#` (R-SKIN-03). */
private val TAGS = listOf("cos#", "part#", "seat#")

/** The tag bones of [base] that [skin] lacks; a size suffix does not matter. */
internal fun missingTags(
    base: Collection<String>,
    skin: Collection<String>,
): Set<String> {
    val have = skin.mapTo(hashSetOf()) { it.substringBefore('@') }
    return base
        .filter { bone -> TAGS.any(bone::startsWith) && bone.substringBefore('@') !in have }
        .toSortedSet()
}

/** The skins of the species that one of the [owners] has. */
internal fun usable(
    known: Set<String>,
    vararg owners: Set<String>,
): Set<String> = known.filterTo(linkedSetOf()) { skin -> owners.any { skin in it } }

/** Why [skin] cannot be put on, or null; null as a skin is the plain look and is always possible. */
internal fun refusal(
    skin: String?,
    known: Set<String>,
    usable: Set<String>,
    tagsMissing: Boolean,
): String? =
    when {
        skin == null -> null
        skin !in known -> SkinReasons.UNKNOWN
        skin !in usable -> SkinReasons.NOT_OWNED
        tagsMissing -> SkinReasons.TAGS
        else -> null
    }

/**
 * The rare colour of a newborn (R-SKIN-01): [rarities] are the chances of the skins, [roll] is 0 until 1. The skins
 * take turns in the order of their ids, each a share of the line as wide as its chance; what is left over is the
 * plain look.
 */
internal fun rolled(
    rarities: Map<String, Double>,
    roll: Double,
): String? {
    var from = 0.0
    for ((skin, chance) in rarities.toSortedMap()) {
        if (chance <= 0.0) continue
        from += chance
        if (roll < from) return skin
    }
    return null
}

/** Whether [genes] show the alleles of a condition such as `color=cc`, the order of the two alleles aside. */
internal fun geneMatches(
    condition: String,
    genes: Map<String, Gene>,
): Boolean {
    val gene = genes[condition.substringBefore('=')] as? Gene.Alleles ?: return false
    val wanted = condition.substringAfter('=', "")
    return wanted.isNotEmpty() && (wanted == gene.first + gene.second || wanted == gene.second + gene.first)
}

/** The chance of each rare skin that a newborn with [genes] can have; a skin with a gene condition it fails is out. */
internal fun chances(
    skins: Map<String, CompiledSkin>,
    genes: Map<String, Gene>,
): Map<String, Double> =
    skins.values
        .filter { it.rarity > 0.0 && (it.gene == null || geneMatches(it.gene.orEmpty(), genes)) }
        .associate { it.id to it.rarity }
