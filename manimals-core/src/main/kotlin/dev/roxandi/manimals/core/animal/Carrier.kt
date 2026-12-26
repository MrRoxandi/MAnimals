package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.DematerializationCause
import dev.roxandi.manimals.api.ModelStatus
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.Species
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.attribute.Attribute
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.entity.Pig
import org.bukkit.persistence.PersistentDataType
import kotlin.math.min

// Marks the entity itself: a species may change its body, but an entity cannot.
private val CARRIER = NamespacedKey(NamespacedId.DEFAULT_NAMESPACE, "carrier")

// An adult pig is a cube of this size at scale 1.
private const val PIG_SIZE = 0.9

// The limits of the scale attribute.
private const val MIN_SCALE = 0.0625
private const val MAX_SCALE = 16.0

// TODO(Q-7): the entity of a carrier; TODO(Q-87): how its hitbox follows the configured one.

/**
 * The entity of a `carrier` body: an invisible, silent pig without AI. A pig is a mob, so it has health, physics and a
 * leash, it stays on peaceful difficulty, and the scale attribute resizes its hitbox. The scale is uniform, so the
 * hitbox is the largest one of the shape of a pig that fits into the configured width and height.
 */
internal val CARRIER_TYPE: Class<Pig> = Pig::class.java

internal val Entity.isCarrier: Boolean
    get() = persistentDataContainer.has(CARRIER, PersistentDataType.BOOLEAN)

/** Makes [mob] the carrier of [body]; safe to repeat. */
internal fun dressCarrier(
    mob: Mob,
    body: BodySpec.Carrier,
) {
    mob.persistentDataContainer.set(CARRIER, PersistentDataType.BOOLEAN, true)
    mob.isInvisible = true
    mob.isSilent = true
    mob.setAware(false)
    (mob as? Pig)?.setAdult()
    val scale = min(body.width, body.height) / PIG_SIZE
    mob.getAttribute(Attribute.SCALE)?.baseValue = scale.coerceIn(MIN_SCALE, MAX_SCALE)
}

internal class CarrierAdmission(
    private val binder: AnimalBinder,
    private val species: Species,
    private val access: ModelAccess,
    private val log: (String) -> Unit,
) {
    fun admit(
        data: Individual,
        at: Location,
        body: Entity?,
        ownerReady: () -> Boolean = { true },
    ): Boolean {
        val policy = data.profile
        val visible = binder.policies.permits(policy, ProfileAction.VISIBILITY, at)
        val result = access.admit(data, at)
        if (result != ModelStatus.READY) log("MAnimals: model_readiness ${data.species}: $result")
        val current = binder.policies.resolve(policy.id, data.species)
        val ready = visible && result == ModelStatus.READY && current === policy
        if (body == null) return ready
        val present = ready && ownerReady() && body.isValid
        val drawn = present && binder.bodyOf(data) === body && binder.trackerOf(data) != null
        if (!drawn) {
            log("MAnimals: model_readiness ${data.species}: no current visible tracker")
            binder.release(body, DematerializationCause.REMOVE)
        }
        return drawn
    }

    @Suppress("ReturnCount")
    fun spawnStored(
        body: Entity,
        at: Location,
    ): Boolean {
        if (body.isValid) return false
        val data = binder.get(body) ?: return false
        val spec = species.get(data.species) ?: return false
        if (!body.isCarrier) return spec.body is BodySpec.Vanilla && body.spawnAt(at)
        if (spec.body !is BodySpec.Carrier || !admit(data, at, null)) return false
        body.isVisibleByDefault = false
        if (!body.spawnAt(at)) return false
        if (body.isValid) binder.bind(body)
        if (admit(data, body.location, body)) return true
        body.remove()
        return false
    }
}
