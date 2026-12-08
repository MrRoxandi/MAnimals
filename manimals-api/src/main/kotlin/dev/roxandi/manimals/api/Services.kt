package dev.roxandi.manimals.api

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
}

/** Reading live animals. */
public interface Animals

/** Reading compiled species and breeds. */
public interface Species

/** Spawning animals and taking them out of the world. */
public interface Spawner

/** The loaded modules. */
public interface Modules {
    /** Every loaded module in load order. */
    public fun all(): List<AnimalModule>

    /** The module of [id], or null when it is not loaded. */
    public fun get(id: NamespacedId): AnimalModule?
}
