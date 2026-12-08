package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.NamespacedId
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
