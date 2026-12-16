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
    /** The behavior templates this stage adds after `extends`, from `stages.<stage>.behavior` (R-BHV, P3-01). */
    public val behaviorTemplates: List<String> = emptyList(),
    public val textures: String? = null,
    public val roles: Map<String, String> = emptyMap(),
    public val fallback: Map<String, String> = emptyMap(),
)

/** What a breed changes in one stage of its species; a null keeps the value of the species (Q-250). */
public data class StageAppearance(
    public val model: String? = null,
    public val item: String? = null,
    public val scale: Double? = null,
    /** A pre-baked texture set with the same bone names as the base model. */
    public val textures: String? = null,
    public val roles: Map<String, String> = emptyMap(),
    public val fallback: Map<String, String> = emptyMap(),
)

/** The bounds a species sets for one gene; an animal keeps its own value inside them. */
public sealed interface GeneSpec {
    /** A number in `min..max`. With [isDuration] the numbers are server ticks. */
    public data class Range(
        public val min: Double,
        public val max: Double,
        public val mutation: Double,
        public val isDuration: Boolean,
        /**
         * The spread of a wild roll of a breed: with a breed mean the roll is `normal(mean, sd)` inside the bounds
         * (R-GEN-06); zero keeps the uniform roll.
         */
        public val sd: Double = 0.0,
    ) : GeneSpec

    /** A pair of alleles; [alleles] are ordered from the most dominant to the most recessive. */
    public data class Alleles(
        public val alleles: List<String>,
    ) : GeneSpec
}

/** A trait a species may have and a newborn may get, with the chance of it (R-GEN-04). */
public data class TraitSpec(
    public val id: String,
    public val chance: Double,
    public val active: Boolean = false,
    public val cost: Double = 0.0,
    public val cooldown: Long = 0,
    public val controller: String? = null,
)

/** A place for cosmetics: its layer, the bones it attaches to and how many items it holds. */
public data class CosmeticSlotSpec(
    public val order: Int,
    public val bones: List<String>,
    public val max: Int,
)

/**
 * A skin of a species (R-SKIN-01): another look for the whole animal, as a model per stage, and its own renders for
 * cosmetics (R-COS-04). Genes and character do not change. [rarity] is the chance that a newborn has it, 0 for none.
 */
public data class CompiledSkin(
    public val id: String,
    public val name: String? = null,
    public val stages: Map<String, StageAppearance> = emptyMap(),
    /** A cosmetic id to its render in this skin; a null render forbids the cosmetic. */
    public val cosmetics: Map<String, CosmeticRender?> = emptyMap(),
    public val rarity: Double = 0.0,
    /** A gene condition such as `color=cc`: only a newborn whose gene shows these alleles can have the skin. */
    public val gene: String? = null,
    public val weight: Double = 1.0,
    public val breeds: Set<String> = emptySet(),
) {
    public fun allows(breed: String?): Boolean = breeds.isEmpty() || breed in breeds
}

/** The `riding:` section of a species (R-RIDE-02, R-RIDE-03, R-RIDE-05). */
public data class RidingSpec(
    /** The cosmetics that must be worn to sit on the animal, usually a saddle. */
    public val requires: Set<String> = emptySet(),
    /** The share of the top speed of each gait: `walk`, `trot` and `gallop`. */
    public val gaits: Map<String, Double> = RidingSpec.DEFAULT_GAITS,
    /** The key of the rider to the action it does, such as `gallop` to `SPRINT`. */
    public val input: Map<String, String> = emptyMap(),
    /** The controller of each situation, such as `ground`, `harness` or `leash` (R-RIDE-02). */
    public val controllers: Map<String, String> = emptyMap(),
    /** The trust that riding needs (R-TAME-06). */
    public val minTrust: Double = RidingSpec.DEFAULT_MIN_TRUST,
    /** The rider falls off when the animal is hurt (R-RIDE-10, `worldguard.dismount_on_damage`). */
    public val dismountOnDamage: Boolean = false,
    /** A flag of `ProtectionFlags` that must allow riding too, such as `manimals-fly`. */
    public val requireFlag: String? = null,
    public val flight: FlightSpec = FlightSpec(),
) {
    public companion object {
        public val DEFAULT_GAITS: Map<String, Double> = mapOf("walk" to 0.4, "trot" to 0.7, "gallop" to 1.0)
        public const val DEFAULT_MIN_TRUST: Double = 50.0
    }
}

/** What a breed changes in its species: the display name, the mean of some genes and its own look. */
public data class CompiledBreed(
    public val id: String,
    public val name: String?,
    public val geneMeans: Map<String, Double>,
    /** The stages the breed changes: the `model.stages.<stage>` of its file over the stages of the species (Q-250). */
    public val stages: Map<String, StageAppearance> = emptyMap(),
    /** The animations the breed adds to those of the species, replacing the ones of the same name. */
    public val animations: Map<String, String> = emptyMap(),
    /** The fallbacks the breed adds to those of the species, replacing the ones of the same name. */
    public val animationFallback: Map<String, String> = emptyMap(),
    public val controller: String? = null,
    public val variants: Map<String, CompiledSkin> = emptyMap(),
    public val roles: Map<String, String> = emptyMap(),
)

/**
 * The `growth:` section of a species: how feeding shortens the growth of a young animal (R-LIFE-03).
 */
public data class GrowthSpec(
    /** The game ticks one favourite mouthful adds to the age; null when feeding does not speed growth up. */
    public val feedBonus: Long? = null,
    /** The most game ticks a day of feeding adds; zero turns the bonus off. */
    public val maxBonusPerDay: Long = 0,
)

/** The `aging:` section of a species: what the `old` stage takes away (R-LIFE-04). */
public data class AgingSpec(
    /** The share of the products of an old animal; 1 keeps all of them. */
    public val productivity: Double = 1.0,
    /** The share of the speed of an old animal. */
    public val speed: Double = 1.0,
    /** The share of the fertility of an old animal. */
    public val fertility: Double = 1.0,
    /** The interval after the lifespan gene when the animal may die. Null disables death from age. */
    public val deathWindow: Long? = null,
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
    /** The `growth:` of the species (R-LIFE-03): how feeding shortens the growth of a young animal. */
    public val growth: GrowthSpec = GrowthSpec(),
    /** The `aging:` of the species (R-LIFE-04): what the `old` stage takes away. */
    public val aging: AgingSpec = AgingSpec(),
    /** The `traits:` of the species by id, with the chance of each at birth (R-GEN-04). */
    public val traits: Map<String, TraitSpec> = emptyMap(),
    /** Null when the species has no configured reproduction. */
    public val reproduction: ReproductionSpec? = null,
    /** Other parent species to offspring species, for configured hybrids. */
    public val hybrids: Map<NamespacedId, NamespacedId> = emptyMap(),
    /** True when animals of the species cannot breed. */
    public val sterile: Boolean = false,
    /** Whether hatching may assign an owner via imprinting. */
    public val imprinting: Boolean = false,
    /** The taming methods of the species, names of [TamingMethods]; empty when the species cannot be tamed. */
    public val taming: Set<String> = emptySet(),
    /** The templates the species extends, the nearest first, for the render lookup of cosmetics (R-COS-04). */
    public val templates: List<String> = emptyList(),
    /** The `riding:` section; null for an animal that cannot be ridden. */
    public val riding: RidingSpec? = null,
    /** The `skins:` of the species by id (R-SKIN-01). */
    public val skins: Map<String, CompiledSkin> = emptyMap(),
    public val variants: Map<String, CompiledSkin> = emptyMap(),
    /** The disease definitions available to this species. */
    public val diseases: Map<String, DiseaseSpec> = emptyMap(),
    public val defaultSkin: String? = null,
    public val ownerBound: Boolean = false,
    public val profile: AnimationProfile? = null,
    public val predatorOf: Set<NamespacedId> = emptySet(),
)
