package dev.roxandi.manimals.api

import dev.roxandi.manimals.api.providers.ProtectionProvider
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Player

/** The entry point of the plugin for addons: the services behind the loaded animals, species, spawner and modules. */
@Suppress("TooManyFunctions")
public interface MAnimals {
    /** Policy service, absent on older implementations. */
    public fun profiles(): AnimalProfiles? = null

    /** Replace the navigator of unmounted carriers. Null restores the built-in navigator. */
    public fun navigator(navigator: Navigator?) {}

    /** Behavior navigation counters. Absent on older hosts. */
    public fun navigation(): NavigationMetrics? = null

    /** The current tick of the persistent game clock, including the configured time scale. */
    public fun gameTick(): Long = 0L

    /** Live animals and their data. */
    public fun animals(): Animals

    /** Species and breeds compiled from the content. */
    public fun species(): Species

    /** Spawning and despawning animals. */
    public fun spawner(): Spawner

    /** The modules that are loaded now. */
    public fun modules(): Modules

    /** What a module may do to a live animal: its needs, its weight, a behavior event and damage. */
    public fun control(): AnimalControl

    /** The text of `lang/` for players, which the animal card and a nameplate show. */
    public fun texts(): Texts

    /** The `card` section of `config.yml`: the animal card and its nameplate (P2-08). */
    public fun card(): CardSettings

    /** The crossing of two animals into a newborn (P3-02), or null without the genetics module. */
    public fun genetics(): Genetics? = null

    /** The configured reproduction module, if enabled. */
    public fun reproduction(): Reproduction? = null

    /** The configured ownership module, if enabled. */
    public fun ownership(): Ownership? = null

    /** Individual home assignments if the ownership implementation supports them. */
    public fun homes(): Homes? = ownership() as? Homes

    /** Durable companion collections, if configured. */
    public fun companions(): Companions? = null

    /** Session checks and optional character integration when the collection is enabled. */
    public fun identities(): Identities? = null

    /** The stored index of owned animals; null when the database is off. */
    public fun ownerIndex(): OwnerIndex? = null

    /** What the regions of the protection bridge allow; null without a bridge: everything is allowed (R-BRG-04). */
    public fun protection(): ProtectionProvider? = null

    /** The configured riding module, if enabled. */
    public fun riding(): Riding? = null

    /** The configured skins module, if enabled. */
    public fun skins(): Skins? = null

    /** The configured cosmetics module, if enabled. */
    public fun cosmetics(): Cosmetics? = null

    /** The cosmetics of the current content by id; empty without content. */
    public fun cosmeticCatalog(): Map<String, Cosmetic> = emptyMap()

    /** The backend that draws the models, or null without a model plugin. */
    public fun models(): dev.roxandi.manimals.api.providers.ModelBackend? = null

    /** Model and viewer checks. Older hosts provide no readiness evidence. */
    public fun modelReadiness(): ModelReadiness? = null

    /** Ambient admission and inspection. Absent on older hosts. */
    public fun populations(): Populations? = null

    /** The configured pet commands module, if enabled. */
    public fun pet(): Pet? = null

    /** The configured storage module, if enabled. */
    public fun storage(): Storage? = null

    /** The table of stored animals; null when the database is off. */
    public fun storedAnimals(): StoredAnimals? = null

    /** The configured taming module, if enabled. */
    public fun taming(): Taming? = null

    /** The stored pedigree and life journal, or null when the database is off (P3-03). */
    public fun pedigree(): Pedigree? = null

    /** The journal travelling with an animal, even on servers without a database. */
    public fun lifeJournal(): LifeJournal? = null
}

/** Records a dated entry on the animal's scheduler. */
public fun interface LifeJournal {
    public fun record(
        animal: Animal,
        detail: String,
    )
}

/** Reading live animals. */
public interface Animals {
    /**
     * Request removal of an unprotected ephemeral animal. Callable from any thread. Never loads a body.
     * Do not block a server thread or assume a completion thread. The caller owns visibility and distance checks.
     */
    public fun retire(id: java.util.UUID): java.util.concurrent.CompletionStage<RetirementResult> =
        java.util.concurrent.CompletableFuture
            .completedFuture(RetirementResult.UNAVAILABLE)

    /** A loaded animal by its persistent MAnimals ID, independent of the entity UUID. */
    public fun loaded(id: java.util.UUID): Animal? = null

    /**
     * The animal of [entity]. Null for a vanilla entity, for data that cannot be read and for a frozen animal, whose
     * species is not in the content now; the data stays on the entity. Call it on the thread of the entity.
     */
    public fun get(entity: Entity): Animal?
}

/** Reading compiled species and breeds. */
public interface Species {
    /** The species of [id] in the current content, or null. */
    public fun get(id: NamespacedId): CompiledSpecies?

    /** Every species of the current content. */
    public fun all(): Collection<CompiledSpecies>
}

/** Spawning animals. */
public interface Spawner {
    /** Core checks [valid] after spawn request listeners, before committing a reserved birth on the owning thread. */
    public fun spawnOffspringIf(
        species: NamespacedId,
        location: Location,
        offspring: Offspring,
        profile: String,
        breed: String? = null,
        valid: () -> Boolean,
    ): Animal? = if (valid()) spawnOffspringProfile(species, location, offspring, profile, breed) else null

    /** Inherit the dam's profile, including when a fertile egg hatches after an unload. */
    public fun spawnOffspringProfile(
        species: NamespacedId,
        location: Location,
        offspring: Offspring,
        profile: String,
        breed: String? = null,
    ): Animal? = if (profile == "legacy") spawnOffspring(species, location, offspring, breed) else null

    /** Explicit selection on the destination thread; unavailable profiles fail before spawning. */
    public fun spawnProfile(
        species: NamespacedId,
        location: Location,
        profile: String,
        breed: String? = null,
    ): Animal? = null

    /**
     * Spawns a newborn with the given inherited data. Returns null when the species, breed, or inherited data
     * cannot be used, or when Paper refuses the spawn. Call it on the owning thread of [location].
     */
    public fun spawnOffspring(
        species: NamespacedId,
        location: Location,
        offspring: Offspring,
        breed: String? = null,
    ): Animal? = null

    /**
     * Spawns a new animal with genes rolled inside the bounds of [species]. Null when the species or the [breed] is
     * unknown or the server refused the spawn. Call it on the thread of [location].
     */
    public fun spawn(
        species: NamespacedId,
        location: Location,
        breed: String? = null,
    ): Animal?
}

/** The loaded modules. */
public interface Modules {
    /** Every loaded module in load order. */
    public fun all(): List<AnimalModule>

    /** The module of [id], or null when it is not loaded. */
    public fun get(id: NamespacedId): AnimalModule?
}

/**
 * The values of the animals that the placeholder bridges show, as `%manimals_count%` in PlaceholderAPI and as
 * `<manimals_count>` in MiniPlaceholders (R-BRG-07). Both bridges read this one service, so the values never differ.
 * The core registers `manimals:core`; an addon may replace it.
 */
public interface PlaceholderService : RegistryEntry {
    /**
     * The value of [key] without the `manimals_` prefix, such as `count`, for [player], or null when there is no such
     * value. Called on the thread of the request, which is not always the server thread.
     */
    public fun value(
        key: String,
        player: Player?,
    ): String?
}

/**
 * The text of `lang/<locale>.yml` for players (R-CFG-14): the language of the client, the language without the
 * country, then English. An addon that shows its own GUI reads its lines here, so every text stays in `lang/`.
 */
public interface Texts {
    /**
     * The line of [key] in the language of [player]; null takes the fallback language, and `{name}` in the text takes
     * the matching value. A key that no language has is shown as it is and named once in the log.
     */
    public fun line(
        key: String,
        player: Player?,
        values: Map<String, String> = emptyMap(),
    ): String
}

// The radius of a nameplate in blocks, measured from the eye of the player to the animal.
private const val TAG_RADIUS = 5.0

/** The `card` section of `config.yml`: the animal card on Shift+right-click and the nameplate (P2-08). */
public data class CardSettings(
    /** The card opens on Shift+right-click of an animal; off turns the GUI off. */
    public val gui: Boolean = true,
    /** A nameplate with the name, the mood and the hunger rises above an animal a sneaking player stands near. */
    public val tags: Boolean = true,
    /** How close a player has to be for the nameplate, in blocks. */
    public val tagRadius: Double = TAG_RADIUS,
    /** Shows the animal card in chat when the inventory GUI is disabled. */
    public val chat: Boolean = false,
)
