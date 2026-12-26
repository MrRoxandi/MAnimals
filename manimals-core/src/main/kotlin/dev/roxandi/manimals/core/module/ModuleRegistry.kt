package dev.roxandi.manimals.core.module

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.Modules
import dev.roxandi.manimals.api.NamespacedId

/** A module graph that cannot be loaded: a cycle, a missing requirement, a duplicate id. */
public class ModuleException(
    message: String,
) : IllegalStateException(message)

/**
 * The modules of the plugin and their load order. A module loads after the ones it [AnimalModule.requires]; a module
 * that another one [AnimalModule.replaces] is left out, and a requirement on it reaches the replacement. Modules that
 * are off for a species or a world are passed as [resolve]'s disabled set by the caller that reads the config.
 */
public class ModuleRegistry(
    private val log: (String) -> Unit = {},
) : Modules {
    private val registered = LinkedHashMap<NamespacedId, AnimalModule>()
    private var ordered: List<AnimalModule> = emptyList()
    private var frozen: Boolean = false

    /** Adds a module; a duplicate id or a call after [freeze] throws. */
    public fun register(module: AnimalModule) {
        check(!frozen) { "the module registry is frozen; ${module.id} is too late" }
        if (module.id in registered) throw IllegalArgumentException("module ${module.id} is registered twice")
        registered[module.id] = module
    }

    /**
     * The modules in load order without [disabled] ones and without the ones that another module replaces. Throws
     * [ModuleException] on a `requires` cycle, a missing requirement and a cycle of replacements.
     */
    public fun resolve(disabled: Set<NamespacedId> = emptySet()): List<AnimalModule> {
        val active = registered.values.filter { it.id !in disabled }
        val byId = active.associateBy { it.id }
        val replacements = replacements(active)
        val result = ArrayList<AnimalModule>()
        val state = HashMap<NamespacedId, Boolean>()

        fun replaced(id: NamespacedId): AnimalModule? {
            var current = id
            val seen = LinkedHashSet<NamespacedId>()
            while (current in replacements) {
                if (!seen.add(current)) {
                    throw ModuleException("replaces cycle: ${(seen + current).joinToString(" -> ")}")
                }
                current = replacements.getValue(current)
            }
            return byId[current]
        }

        fun visit(
            module: AnimalModule,
            path: List<NamespacedId>,
        ) {
            when (state[module.id]) {
                true -> {
                    return
                }

                false -> {
                    val cycle = (path.dropWhile { it != module.id } + module.id).joinToString(" -> ")
                    throw ModuleException("requires cycle: $cycle")
                }

                null -> {
                    // The first visit; the work goes on below.
                }
            }
            state[module.id] = false
            module.requires.forEach { required ->
                val dependency =
                    replaced(required)
                        ?: throw ModuleException("module ${module.id} requires $required, which is not loaded")
                visit(dependency, path + module.id)
            }
            state[module.id] = true
            result += module
        }

        // Modules of a cycle are all replaced, so nothing below would visit them.
        replacements.keys.forEach { replaced(it) }
        active.filter { it.id !in replacements }.forEach { visit(it, emptyList()) }
        return result
    }

    /** Stops changes; the load order is fixed by the core after [resolve]. */
    public fun freeze() {
        frozen = true
    }

    /** Stores the order the core loaded the modules in. */
    public fun loaded(modules: List<AnimalModule>) {
        check(!frozen) { "the module registry is frozen" }
        ordered = java.util.List.copyOf(modules)
    }

    public override fun all(): List<AnimalModule> = ordered

    public override fun get(id: NamespacedId): AnimalModule? = ordered.firstOrNull { it.id == id }

    private fun replacements(active: List<AnimalModule>): Map<NamespacedId, NamespacedId> {
        val result = LinkedHashMap<NamespacedId, NamespacedId>()
        active.forEach { module ->
            module.replaces.forEach { replaced ->
                val previous = result[replaced]
                if (previous != null && previous != module.id) {
                    log("$replaced is replaced by ${module.id} and $previous; ${module.id} wins")
                }
                result[replaced] = module.id
            }
        }
        return result
    }
}
