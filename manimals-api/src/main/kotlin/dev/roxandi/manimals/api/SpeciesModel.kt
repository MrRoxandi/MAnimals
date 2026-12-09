package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ItemRef
import org.bukkit.entity.EntityType

/** How a species gets around; it picks the default movement controller and behavior templates. */
public enum class MovementClass {
    GROUND,
    FLYING,
    WATER,
    AMPHIBIOUS,
    HOVER,
}

/** The entity that carries an animal. */
public sealed interface BodySpec {
    /** A vanilla entity. */
    public data class Vanilla(
        public val type: EntityType,
    ) : BodySpec

    /** An invisible carrier with a hitbox of its own, in blocks. */
    public data class Carrier(
        public val width: Double,
        public val height: Double,
    ) : BodySpec
}

/** One life stage; [duration] is in server ticks, null when the stage has no end. */
public data class StageSpec(
    public val name: String,
    public val model: String?,
    public val item: String?,
    public val scale: Double,
    public val duration: Long?,
    public val rideable: Boolean?,
)

/** The bounds a species sets for one gene; an animal keeps its own value inside them. */
public sealed interface GeneSpec {
    /** A number in `min..max`. With [isDuration] the numbers are server ticks. */
    public data class Range(
        public val min: Double,
        public val max: Double,
        public val mutation: Double,
        public val isDuration: Boolean,
    ) : GeneSpec

    /** A pair of alleles; [alleles] are ordered from the most dominant to the most recessive. */
    public data class Alleles(
        public val alleles: List<String>,
    ) : GeneSpec
}

/** A place for cosmetics: its layer, the bones it attaches to and how many items it holds. */
public data class CosmeticSlotSpec(
    public val order: Int,
    public val bones: List<String>,
    public val max: Int,
)

/** What a breed changes in its species: the display name and the mean of some genes. */
public data class CompiledBreed(
    public val id: String,
    public val name: String?,
    public val geneMeans: Map<String, Double>,
)

/** One species as compiled from the content; immutable, a reload builds a new one. */
public data class CompiledSpecies(
    public val id: NamespacedId,
    public val name: String?,
    public val body: BodySpec,
    public val movement: MovementClass,
    /** In the order of the file. */
    public val stages: List<StageSpec>,
    public val modules: List<NamespacedId>,
    /** The animation names of the model to the standard names they stand for. */
    public val animations: Map<String, String>,
    /** A standard animation to the one played when the model lacks it. */
    public val animationFallback: Map<String, String>,
    public val tags: Set<String>,
    public val genes: Map<String, GeneSpec>,
    /** The mean of each character axis of the species, from `personality:`; an axis that is not set has 0.5. */
    public val personality: Map<String, Double>,
    /** The needs of the species from `needs:` (R-NEED-01); a need that is not set is not tracked. */
    public val needs: Map<NamespacedId, NeedSpec> = emptyMap(),
    public val breeds: Map<String, CompiledBreed>,
    public val cosmeticSlots: Map<String, CosmeticSlotSpec>,
    /** The most separate models attached at once, or null for no limit. */
    public val maxAttached: Int?,
    /** The vanilla AI goals taken away from the body, such as `minecraft:panic`. */
    public val removedGoals: Set<NamespacedId>,
    /** The `drops:` table, used when no loot provider of another plugin has [deathLoot]. */
    public val drops: DropTable = DropTable(),
    /** The table of a loot plugin from `death_loot:`, such as `roseloot:chicken`; null when the species has none. */
    public val deathLoot: ItemRef? = null,
    /** The `products:` of the species by key (R-PRD-03): what it gives by a timer or by an action. */
    public val products: Map<String, ProductSpec> = emptyMap(),
)
