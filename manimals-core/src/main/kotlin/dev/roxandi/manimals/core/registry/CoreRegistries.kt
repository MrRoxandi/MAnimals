package dev.roxandi.manimals.core.registry

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.Registry
import dev.roxandi.manimals.api.RegistryEntry
import dev.roxandi.manimals.api.RegistryKinds

/**
 * A registry of one kind. A second registration of an id needs `override = true`; two overrides are decided by their
 * priority (the greater wins, an equal priority goes to the later one) and every conflict is logged. After [freeze]
 * any change throws [IllegalStateException], so a module cannot add a type once the content was compiled.
 */
public class SimpleRegistry<T : RegistryEntry>(
    private val kind: String,
    private val log: (String) -> Unit = {},
) : Registry<T> {
    private val entries = LinkedHashMap<NamespacedId, T>()
    private val decorators = HashMap<NamespacedId, MutableList<Decorator<T>>>()
    private var frozen: Boolean = false

    private class Decorator<T>(
        val priority: Int,
        val apply: (T) -> T,
    )

    public override fun get(id: NamespacedId): T? {
        val base = entries[id] ?: return null
        return decorators[id].orEmpty().fold(base) { current, decorator -> decorator.apply(current) }
    }

    public override fun all(): Collection<T> = entries.keys.mapNotNull(::get)

    public override fun register(
        entry: T,
        override: Boolean,
    ) {
        writable("register")
        val old = entries[entry.id]
        when {
            old == null -> {
                entries[entry.id] = entry
            }

            !override -> {
                throw IllegalStateException("$kind ${entry.id} is registered twice; pass override = true")
            }

            entry.priority >= old.priority -> {
                entries[entry.id] = entry
                log("$kind ${entry.id}: priority ${entry.priority} replaces priority ${old.priority}")
            }

            else -> {
                log("$kind ${entry.id}: priority ${entry.priority} ignored, priority ${old.priority} stays")
            }
        }
    }

    public override fun decorate(
        id: NamespacedId,
        priority: Int,
        decorator: (T) -> T,
    ) {
        writable("decorate")
        if (id !in entries) throw IllegalArgumentException("cannot decorate $kind $id: it is not registered")
        val list = decorators.getOrPut(id) { ArrayList() }
        list += Decorator(priority, decorator)
        list.sortBy { it.priority }
    }

    /** Stops every change; reads keep working. */
    public fun freeze() {
        frozen = true
    }

    public val isFrozen: Boolean get() = frozen

    private fun writable(action: String) {
        check(!frozen) { "the $kind registry is frozen; $action is too late" }
    }
}

/** The registries of the core: one of every kind in [RegistryKinds]. */
public class CoreRegistries(
    private val log: (String) -> Unit = {},
) : Registries {
    private val registries: Map<String, SimpleRegistry<RegistryEntry>> =
        RegistryKinds.ALL.associateWith { kind -> SimpleRegistry<RegistryEntry>(kind, log) }

    @Suppress("UNCHECKED_CAST")
    public override fun <T : RegistryEntry> registry(kind: String): Registry<T> =
        (registries[kind] as? Registry<T>)
            ?: throw IllegalArgumentException(
                "unknown registry \"$kind\"; known: ${RegistryKinds.ALL.joinToString()}",
            )

    /** Freezes every registry after the modules have registered their types. */
    public fun freeze() {
        registries.values.forEach { it.freeze() }
    }
}
