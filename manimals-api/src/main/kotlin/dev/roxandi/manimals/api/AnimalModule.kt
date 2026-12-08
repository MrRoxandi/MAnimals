package dev.roxandi.manimals.api

import java.util.UUID

/** One animal of the world. The core keeps its data; modules and addons only read it. */
public interface Animal {
    /** The id of this animal; it survives a server restart and a move to an item. */
    public val id: UUID

    /** The species this animal was spawned as. */
    public val species: NamespacedId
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
 * A unit of the plugin, built in exactly like an addon: a built-in module and a third-party one implement the same
 * interface. The core registers every module in `onLoad` and then calls [onLoad]; after that the type registries are
 * frozen. [onEnable], [onReload] and [onDisable] follow the plugin lifecycle, and [onTick]/[onCatchUp] are called for
 * every animal the module is enabled for.
 */
public interface AnimalModule {
    /** The id of the module, such as `manimals:needs` or `truffles:hunting`. */
    public val id: NamespacedId

    /** Modules that have to finish [onLoad] before this one; a missing one is an error. */
    public val requires: Set<NamespacedId> get() = emptySet()

    /** Modules whose place this one takes; the replaced one is not loaded, and `requires` of it reach this one. */
    public val replaces: Set<NamespacedId> get() = emptySet()

    /** Registers the types of the module; the registries are frozen after it returns. */
    public fun onLoad(registries: Registries) {}

    /** The first content snapshot is ready; the module may start working. */
    public fun onEnable(snapshot: ContentSnapshot) {}

    /** A reload succeeded and the snapshot is new; the old one is gone only after this returns. */
    public fun onReload(snapshot: ContentSnapshot) {}

    /** The plugin stops: save what is dirty and let go of the world. */
    public fun onDisable() {}

    /** One simulation tick of [animal] at [lod]. */
    public fun onTick(
        animal: Animal,
        lod: Lod,
    ) {}

    /** [elapsed] ticks passed while the animal was not simulated; catch up in one step. */
    public fun onCatchUp(
        animal: Animal,
        elapsed: Long,
    ) {}
}
