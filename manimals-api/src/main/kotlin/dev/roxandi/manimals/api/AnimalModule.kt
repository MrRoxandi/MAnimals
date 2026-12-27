package dev.roxandi.manimals.api

import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID

/** One animal of the world. The core keeps its data; modules and addons only read it. */
public interface Animal {
    /** Immutable policy at observation time. Recheck through AnimalControl before acting. */
    public val profile: AnimalProfile get() = AnimalProfile.LEGACY

    /** The id of this animal; it survives a server restart and a move to an item. */
    public val id: UUID

    /** The species this animal was spawned as. */
    public val species: NamespacedId

    /** The breed of this animal, or null when it has none. */
    public val breed: String? get() = null

    /** The satisfaction of each need in 0…100, as it was last stored; empty until a needs module ran. */
    public val needs: Map<NamespacedId, Double> get() = emptyMap()

    /** The weight as a share 0…1 of the best weight of the species (R-NEED-03); 1 until a needs module ran. */
    public val weight: Double get() = 1.0

    /** Every gene of this animal by name, number genes and pairs of alleles alike. */
    public val genes: Map<String, Gene> get() = emptyMap()

    /** The number genes of this animal by name, such as `yield`; empty for a gene that is a pair of alleles. */
    public val geneNumbers: Map<String, Double>
        get() =
            genes.mapNotNull { (name, gene) -> (gene as? Gene.Number)?.let { name to it.value } }.toMap()

    /** The strength of each axis of character in 0…1, as it was rolled at birth (R-PERS-01). */
    public val personality: Map<String, Double> get() = emptyMap()

    /** The traits of this animal, such as a fast one (R-GEN-04). */
    public val traits: Set<String> get() = emptySet()

    /** The skin of this animal (R-SKIN-01), or null for its own look. */
    public val skin: String? get() = null

    /** Natural colour variant, or null if none was selected. Independent of the cosmetic [skin]. */
    public val variant: String? get() = null

    /** The life stage of this animal (R-LIFE-01), such as `adult`; null before the core has aged it once. */
    public val stage: String? get() = null

    /** Game-clock ticks this animal has spent loaded so far. */
    public val livedTicks: Long get() = 0L
}

/** How much of the simulation runs for one animal. */
public enum class Lod {
    /** Near a player: the whole automaton, animations, particles and sounds. */
    FULL,

    /** Further away: needs and simple goals, the automaton less often, without effects. */
    SIMPLE,

    /** The chunk is loaded but no player is near: needs and mood only. */
    SLEEPING,
}

/**
 * A built-in or external capability. [AnimalAddon] submits external modules before content compilation.
 * The host calls [onLoad] in dependency order and then freezes the registries. [onEnable], [onReload]
 * and [onDisable] follow the owning plugin's lifecycle. [onSimulate] receives both regular turns and
 * catch-up turns; check [SimulationTurn.catchUp] to distinguish them.
 */
public interface AnimalModule {
    /** Assigned by the host for external modules. Null for built-ins and older implementations. */
    public val origin: ModuleOrigin? get() = null

    /** The id of the module, such as `manimals:needs` or `truffles:hunting`. */
    public val id: NamespacedId

    /** Modules that have to finish [onLoad] before this one; a missing one is an error. */
    public val requires: Set<NamespacedId> get() = emptySet()

    /** Modules whose place this one takes; the replaced one is not loaded, and `requires` of it reach this one. */
    public val replaces: Set<NamespacedId> get() = emptySet()

    /** Register types here. Registries freeze after the last module finishes loading. */
    public fun onLoad(registries: Registries) {}

    /** The first content snapshot is ready; the module may start working. */
    public fun onEnable(snapshot: ContentSnapshot) {}

    /** A reload succeeded and the snapshot is new; the old one is gone only after this returns. */
    public fun onReload(snapshot: ContentSnapshot) {}

    /** The plugin stops: save what is dirty and let go of the world. */
    public fun onDisable() {}

    /** An active body is ready on its owning thread. Reloading a compatible binding does not repeat this. */
    public fun onMaterialize(animal: Animal) {}

    /** Flush cached data to this module's section before the body is saved or copied. Do not start another save. */
    public fun onCheckpoint(animal: Animal) {}

    /** Release body caches on unload, freeze, shutdown, death or retirement. Keep durable ownership and cargo. */
    public fun onDematerialize(animal: Animal) {}

    /** An ephemeral animal was permanently removed without dying. */
    public fun onRetire(animal: Animal) {}

    /**
     * One simulation turn of [turn]'s animal. A usual tick stands for one game tick; after a load the turn stands for
     * the whole gap (R-SIM-05), so a module that multiplies by [SimulationTurn.elapsed] gives the same result as the
     * ticks it missed (R-SIM-06).
     */
    public fun onSimulate(turn: SimulationTurn) {}

    /**
     * Confirmed death only, including a frozen body. Drop permanent state for [Animal.id].
     */
    public fun onForget(animal: Animal) {}

    /**
     * [player] right-clicked [animal] with [item] in the main hand, after the feeding has not taken the click. A module
     * that handles it, such as milking, returns true and the click is cancelled. Called on the thread of the animal.
     */
    public fun onInteract(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): Boolean = false
}

/** One simulation turn of one animal, as a module sees it. */
public data class SimulationTurn(
    /** The animal as it was saved before this turn; read its needs with [AnimalControl.needs]. */
    public val animal: Animal,
    /** How much of the simulation runs for the animal now (R-SIM-01…03). */
    public val lod: Lod,
    /** Game ticks this turn stands for: 1 on a usual tick, the loaded gap after a catch-up (R-SIM-05). */
    public val elapsed: Long,
    /** The turn covers a gap of game time, not one tick (R-SIM-05). */
    public val catchUp: Boolean = false,
    /** The horizontal speed of the body in blocks per tick, which scales the decay of the needs (R-NEED-01). */
    public val speed: Double = 0.0,
    /** The season of the world now, one of [dev.roxandi.manimals.api.providers.Seasons]; null without a provider. */
    public val season: String? = null,
)
