package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.AnimalAddon
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleRegistration
import dev.roxandi.manimals.api.NamespacedId
import org.bukkit.plugin.Plugin

/** Bind submissions to the actual plugin. Publish its batch only after a successful callback. */
internal fun externalModules(
    services: MAnimals,
    plugins: Array<Plugin>,
): MutableMap<NamespacedId, ExternalModule> {
    val pending = linkedMapOf<NamespacedId, ExternalModule>()
    for (owner in plugins) {
        if (owner !is AnimalAddon) continue
        owner.attempt("registration") {
            val batch = linkedMapOf<NamespacedId, ExternalModule>()
            val thread = Thread.currentThread()
            var open = true
            val registration =
                object : ModuleRegistration {
                    override val api = services

                    override fun register(value: AnimalModule) {
                        check(Thread.currentThread() === thread && open) { "Module registration is closed" }
                        val module = ExternalModule(owner, value)
                        val id = module.id
                        require(id !in pending && id !in batch) { "Duplicate module $id" }
                        batch[id] = module
                    }
                }
            try {
                owner.registerModules(registration)
            } finally {
                open = false
            }
            pending.putAll(batch)
        }
    }
    return pending
}
