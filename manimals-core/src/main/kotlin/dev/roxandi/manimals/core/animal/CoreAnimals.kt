package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.Species
import org.bukkit.entity.Entity
import java.util.concurrent.ConcurrentHashMap

/**
 * Reads animals from their entities. An entity without the saved data is not an animal. An animal whose species left
 * the content is frozen: the data stays, a warning is logged once, and it is an animal again when the species returns.
 */
public class CoreAnimals(
    private val species: Species,
    private val codec: IndividualCodec,
    private val log: (String) -> Unit,
) : Animals {
    // What was warned about already: species ids and the ids of entities with unreadable data.
    private val warned = ConcurrentHashMap.newKeySet<Any>()

    public override fun get(entity: Entity): Individual? {
        val individual = read(entity) ?: return null
        val id = individual.species
        val spec = species.get(id)
        if (spec == null) {
            warnOnce(id, "there is no species $id; its animals are frozen until it returns")
        } else {
            warned.remove(id)
        }
        return spec?.let(individual::within)
    }

    private fun read(entity: Entity): Individual? =
        try {
            codec.read(entity.persistentDataContainer)
        } catch (e: IllegalArgumentException) {
            warnOnce(entity.uniqueId, "the data of entity ${entity.uniqueId} is left as it is: ${e.message}")
            null
        }

    private fun warnOnce(
        about: Any,
        message: String,
    ) {
        if (warned.add(about)) log("MAnimals: $message")
    }
}
