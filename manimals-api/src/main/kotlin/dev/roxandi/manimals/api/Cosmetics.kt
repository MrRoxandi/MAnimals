package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ModelTransform
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/** How a cosmetic is drawn on one species (R-COS-03). */
public sealed interface CosmeticRender {
    /** Shows the hidden bone `part#<part>` of the model of the species. */
    public data class Part(
        public val part: String,
    ) : CosmeticRender

    /** Puts [model] on the bone [bone] (`cos#…`); [sizeFromBone] picks a size variant from the bone (R-COS-06). */
    public data class Attach(
        public val model: String,
        public val bone: String?,
        public val fit: ModelTransform = ModelTransform(),
        public val sizeFromBone: Boolean = false,
    ) : CosmeticRender

    /** Several renders of one item. */
    public data class Composite(
        public val pieces: List<CosmeticRender>,
    ) : CosmeticRender
}

/**
 * A cosmetic of `cosmetics/<id>.yml` (R-COS-01). [items] maps an item reference to its variant, null for the base one.
 * The renders are by species id, by template and the default; a `null` render means "cannot be worn" (R-COS-04), which
 * is told from a missing key by the keys of the maps.
 */
public class Cosmetic
    @JvmOverloads
    constructor(
        public val id: String,
        public val items: Map<String, String?>,
        public val slot: String,
        public val species: Map<String, CosmeticRender?>,
        public val templates: Map<String, CosmeticRender?>,
        public val hasDefault: Boolean,
        public val default: CosmeticRender?,
        /** A variant by name to the bones it tints; used for dyes. */
        public val tint: Map<String, List<String>> = emptyMap(),
        public val hides: List<String> = emptyList(),
        public val enables: List<String> = emptyList(),
        public val conflicts: List<String> = emptyList(),
        public val requiresStage: String? = null,
        public val effects: CosmeticEffects = CosmeticEffects(),
    )

/** Equipment bonuses and model overrides, keyed by motion or variant name. */
public data class CosmeticEffects(
    public val armor: Double = 0.0,
    public val sounds: Map<String, String> = emptyMap(),
    public val animations: Map<String, String> = emptyMap(),
    public val models: Map<String, String> = emptyMap(),
    public val fits: Map<String, ModelTransform> = emptyMap(),
)

/** The reasons that a cosmetic is not put on (R-COS-05). */
public object CosmeticReasons {
    public const val NOT_A_COSMETIC: String = "not_a_cosmetic"
    public const val NO_RENDER: String = "no_render"
    public const val NO_BONE: String = "no_bone"
    public const val STAGE: String = "stage"
    public const val SLOT_FULL: String = "slot_full"
    public const val CONFLICT: String = "conflict"
    public const val TOO_MANY: String = "too_many"
    public const val NO_SLOT: String = "no_slot"
    public const val NOT_ALLOWED: String = "not_allowed"
}

/** Cosmetics on animals (P4-05). */
public interface Cosmetics {
    /** Every cosmetic of the current content by id. */
    public fun catalog(): Map<String, Cosmetic>

    /** What [animal] wears: a slot to the ids of the cosmetics in it, in the order they were put on. */
    public fun worn(animal: Animal): Map<String, List<String>>

    /** What the worn cosmetics of [animal] enable, such as `riding` or `harness` (R-COS-08). */
    public fun enabled(animal: Animal): Set<String>

    /** The cosmetic that [item] stands for, or null. */
    public fun of(item: ItemStack): Cosmetic?

    /** Why [item] cannot be put on [animal], one of [CosmeticReasons], or null when it can. */
    public fun check(
        animal: Animal,
        item: ItemStack,
    ): String?

    /** Puts [item] on [animal] for [player]; returns the reason of [CosmeticReasons] when it did not, else null. */
    public fun equip(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): String?

    /** Takes what is in [slot] off and gives it back to [player]; false when the slot is empty. */
    public fun unequip(
        animal: Animal,
        player: Player,
        slot: String,
    ): Boolean
}
