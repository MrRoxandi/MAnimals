package dev.roxandi.manimals.api

import org.bukkit.Location
import org.bukkit.entity.Mob
import org.bukkit.entity.Player

/** A kind of need an animal may have, such as `manimals:hunger` (R-NEED). */
public interface NeedType : RegistryEntry

/** One axis of character, such as `manimals:bravery` (R-PERS-01); an addon registers its own. */
public interface PersonalityAxis : RegistryEntry

/** A kind of emotion, such as `manimals:fear` (R-EMO-01). */
public interface EmotionType : RegistryEntry

/** What an animal does at a station (R-STN-02, R-STN-03). */
public enum class StationUse {
    /** It is only a point of interest, such as a nest. */
    NONE,

    /** It eats from the station, which must hold an inventory. */
    FEED,

    /** It drinks from the station, such as a water cauldron. */
    DRINK,

    /** It sleeps there; the station keeps its dirt. */
    HOME,
}

/**
 * A kind of station an animal looks for: a feeder, a drinker, a nest, an incubator, a stall, a coop, a hive
 * (R-STN-01). A station type is a block or a piece of furniture; `stations.blocks` of `config.yml` maps blocks to it.
 */
public interface StationType : RegistryEntry {
    /** What an animal does when it reaches the station. */
    public val use: StationUse get() = StationUse.NONE
}

/**
 * The `needs.<id>` section of a species: how fast one need falls and the thresholds of its events (R-NEED-01,
 * R-NEED-08). Every number is a satisfaction in 0…100, where 100 is fully satisfied.
 */
public data class NeedSpec(
    /** Satisfaction lost per game tick before the multipliers of R-NEED-01; null takes the default of the need. */
    public val decay: Double? = null,
    /** Below this the need is low and `need_low` is sent. */
    public val low: Double = NeedSpec.DEFAULT_LOW,
    /** Below this the need is critical and `need_critical` is sent. */
    public val critical: Double = NeedSpec.DEFAULT_CRITICAL,
    /** The rations of R-PRD-01, names of `tags/diet.yml`; an empty list means the need has no food. */
    public val diet: List<String> = emptyList(),
    /** The favourite food of R-PRD-02 as an item reference or a ration name; null for none. */
    public val favorite: String? = null,
    /**
     * How much faster this need falls in a season, by the names of [dev.roxandi.manimals.api.providers.Seasons]; a
     * season without an entry is 1 (R-NEED-01). Ignored without a `SeasonProvider` (R-BRG-02).
     */
    public val seasons: Map<String, Double> = emptyMap(),
) {
    public companion object {
        /** The low threshold of R-NEED-08. */
        public const val DEFAULT_LOW: Double = 30.0

        /** The critical threshold of R-NEED-08. */
        public const val DEFAULT_CRITICAL: Double = 10.0
    }
}

/**
 * What a module may do to a live animal: read and change the needs and the weight, send a behavior event and hurt
 * the body. Call every method on the thread of the animal.
 */
@Suppress("TooManyFunctions")
public interface AnimalControl {
    /** Current effective policy by ID on the animal thread. Null for frozen or unavailable bodies. */
    public fun profile(animal: Animal): AnimalProfile? = animal.profile

    /** Recheck this before performing a module action, including from event callbacks. */
    public fun allows(
        animal: Animal,
        capability: String,
    ): Boolean = profile(animal)?.allows(capability) == true

    /** The loaded body of [animal]. Use it only on the owning entity thread. */
    public fun body(animal: Animal): Mob? = null

    /** Flush current module state to the body before taking an entity snapshot. */
    public fun save(animal: Animal): Unit = Unit

    /** Replaces the movement effects of the current equipment in layer order. */
    public fun equipment(
        animal: Animal,
        effects: List<CosmeticEffects>,
    ) {}

    /** Override the movement animation and lean in degrees while mounted. Null clears the override. */
    public fun ridingPose(
        animal: Animal,
        animation: String?,
        pitch: Double,
        roll: Double,
    ) {}

    /** The type of a station at [location], on the owning region. */
    public fun stationAt(location: Location): NamespacedId? = null

    /** Whether the animal's behavior is in the named full state path, such as `activity/brood/sit`. */
    public fun inState(
        animal: Animal,
        path: String,
    ): Boolean = false

    /** Reads [codec]'s section of the latest live data. An unsupported or invalid section throws. */
    public fun <T : Any> readData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
    ): T? = null

    /** Replaces [codec]'s section without changing other modules' data. Returns false if the animal is unloaded. */
    public fun <T : Any> writeData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
    ): Boolean = false

    /**
     * Replaces an existing section before running [deliver] synchronously on the owning thread.
     * Return true from [deliver] once the effect succeeds. An explicit false restores the old section
     * if the same animal remains loaded and no listener replaced the reservation, even after revocation.
     * Unsupported controls return false without running [deliver].
     */
    public fun <T : Any> reserveData(
        animal: Animal,
        codec: ModuleDataCodec<T>,
        value: T,
        deliver: () -> Boolean,
    ): Boolean = false

    /** The satisfaction of each need of [animal] in 0…100, as it was last stored; empty before a needs module ran. */
    public fun needs(animal: Animal): Map<NamespacedId, Double>

    /** Stores [values] as the satisfaction of the needs of [animal], every one kept in 0…100. */
    public fun setNeeds(
        animal: Animal,
        values: Map<NamespacedId, Double>,
    )

    /** The weight of [animal] as a share 0…1 of the best weight of its species (R-NEED-03). */
    public fun weight(animal: Animal): Double

    /** Stores the weight of [animal], kept in 0…1. */
    public fun setWeight(
        animal: Animal,
        value: Double,
    )

    /** Gives [animal] the skin [skin] of its species (null: the plain look) and draws it again; false if not loaded. */
    public fun setSkin(
        animal: Animal,
        skin: String?,
    ): Boolean = false

    /** The tracker of the model drawn on [animal], or null when it has none. */
    public fun tracker(animal: Animal): dev.roxandi.manimals.api.providers.ModelTracker? = null

    /** The model that is drawn on [animal], or null when it has none. */
    public fun modelOf(animal: Animal): NamespacedId? = null

    /** Sends [event] to the behavior of [animal], as `on: <event>` receives it (R-BHV-06). */
    public fun emit(
        animal: Animal,
        event: String,
        args: Map<String, Any> = emptyMap(),
    )

    /** Whether the current behavior can receive this command. Does not evaluate guards or player access. */
    public fun handlesPetCommand(
        animal: Animal,
        name: String,
    ): Boolean = false

    /**
     * For pet providers after authorization. Check the handler again and queue one event.
     * [valid] rechecks access on the animal's thread before dispatch. Players should use [Pet.submit].
     */
    public fun enqueuePetCommand(
        animal: Animal,
        name: String,
        valid: () -> Boolean,
    ): PetCommandResult = PetCommandResult.Rejected(PetCommandFailure.UNAVAILABLE)

    /** As [enqueuePetCommand], retaining the authorizing player ID for command observations. */
    public fun enqueuePetCommandFrom(
        animal: Animal,
        name: String,
        player: java.util.UUID,
        valid: () -> Boolean,
    ): PetCommandResult = enqueuePetCommand(animal, name, valid)

    /** Hurts [animal] by [amount] health points; [cause] is the reason, such as `starvation` (R-NEED-03). */
    public fun damage(
        animal: Animal,
        amount: Double,
        cause: String,
    )

    /** The share 0…1 of the best health of the body of [animal]; 1 while it has no living body. */
    public fun health(animal: Animal): Double = 1.0

    /** The leading emotion of [animal] as a mood id (R-EMO-02), such as `calm` or `panic`. */
    public fun mood(animal: Animal): String = CALM

    /**
     * The farm the products of [animal] come from (R-PRD-04): the name of the owner or a region. Until animals have
     * owners it is the name of the world the animal lives in (TODO(Q-245)).
     */
    public fun farm(animal: Animal): String = ""

    /**
     * Gives one product of [animal]: the items of [product] with [data] written into them (R-PRD-04). With a [player]
     * the items go to the inventory of the player and the tool of the hand is taken when the product says so;
     * without one they land at the station of the product or at the animal. Call it on the thread of the animal.
     */
    public fun produce(
        animal: Animal,
        product: ProductSpec,
        data: Map<String, String>,
        player: Player? = null,
    ) {}
}

/** The mood of an animal that no emotion leads (R-EMO-02). */
public const val CALM: String = "calm"
