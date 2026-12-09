package dev.roxandi.manimals.api

import org.bukkit.Location
import org.bukkit.entity.Entity

/** The entry point of the plugin for addons: the services behind the loaded animals, species, spawner and modules. */
public interface MAnimals {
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
}

/** Reading live animals. */
public interface Animals {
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
