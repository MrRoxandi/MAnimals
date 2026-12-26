package dev.roxandi.manimals.api

import java.util.function.Function

/**
 * Implement on the main plugin class and declare MAnimals as a required server dependency loaded BEFORE
 * the add-on. MAnimals calls this once after plugin load, before compiling content or enabling the add-on.
 */
public fun interface AnimalAddon {
    /** Register synchronously. An exception discards this plugin's submissions. */
    public fun registerModules(registration: ModuleRegistration)
}

/** Startup-only registration, scoped to the declaring plugin and the calling thread. */
public interface ModuleRegistration {
    /** Checks a qualified built-in module id, such as `manimals:riding`, without exposing live services. */
    public fun hasBuiltin(id: String): Boolean

    /**
     * Submit a uniquely namespaced capability. Its [AnimalModule.onLoad] may register one behavior state
     * with the same id. Replacements and writes to other registries are unsupported.
     */
    public fun register(value: AnimalModule)

    /** Java convenience for a state-only module. All ids, including dependencies, must be qualified. */
    public fun registerState(
        id: String,
        dependencies: Set<String>,
        choices: Map<String, Set<String>>,
        factory: Function<Map<String, String>, BehaviorState>,
    ) {
        val key = requireNotNull(NamespacedId.parse(id)) { "Invalid module id: $id" }
        val required = dependencies.map { requireNotNull(NamespacedId.parse(it)) { "Invalid dependency: $it" } }
        register(
            object : AnimalModule, BehaviorStateType {
                override val id = key
                override val requires = required.toSet()
                override val parameterChoices = choices

                override fun onLoad(registries: Registries) = registries.behaviorStates.register(this)

                override fun create(params: Map<String, String>): BehaviorState = factory.apply(params)
            },
        )
    }
}

/** Startup provenance from the owning plugin's metadata and the accepted module declaration. */
public class ModuleOrigin(
    public val plugin: String,
    public val version: String,
    public val id: String,
    dependencies: Set<String>,
) {
    public val dependencies: Set<String> = java.util.Set.copyOf(dependencies)
}
