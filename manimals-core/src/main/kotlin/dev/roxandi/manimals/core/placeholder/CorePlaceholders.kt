package dev.roxandi.manimals.core.placeholder

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PlaceholderService
import dev.roxandi.manimals.api.providers.PlaceholderProvider
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.behavior.local
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import java.util.Locale
import kotlin.math.hypot

/** The id of the core service and of its placeholder provider: `manimals:core`. */
internal val CORE_ID: NamespacedId = NamespacedId.of("core")

// The server ticks one second of movement.
private const val TICKS_PER_SECOND = 20.0

/**
 * The values that both placeholder bridges show (R-BRG-07): the animals loaded now and, while a player rides one,
 * its speed in blocks a second and its mood. [mood] answers with the leading emotion of an animal.
 */
internal class CorePlaceholders(
    private val tracked: () -> Int,
    private val animal: (Entity) -> Individual?,
    private val mood: (Individual) -> String,
    private val vehicle: (Player) -> Entity? = { it.vehicle },
) : PlaceholderService {
    override val id: NamespacedId get() = CORE_ID

    override fun value(
        key: String,
        player: Player?,
    ): String? =
        when (key) {
            "count" -> {
                tracked().toString()
            }

            // Riding does not keep stamina yet (R-RIDE-04 comes with P4-07).
            // TODO(Q-181)
            "mount_stamina" -> {
                null
            }

            "mount_speed" -> {
                mount(player)?.let { speed(it) }
            }

            // A scoreboard may expand placeholders anywhere. Reading an animal can bind its model and goals.
            "mount_mood" -> {
                mount(player)?.let(animal)?.let(mood)
            }

            else -> {
                null
            }
        }

    private fun mount(player: Player?): Entity? = player?.takeIf { it.local() }?.let(vehicle)?.takeIf { it.local() }

    private fun speed(body: Entity): String =
        String.format(Locale.ROOT, "%.1f", hypot(body.velocity.x, body.velocity.z) * TICKS_PER_SECOND)
}

/** The provider of the core: it leaves the placeholders of other plugins as they are. */
internal object UnknownPlaceholders : PlaceholderProvider {
    override val id: NamespacedId get() = CORE_ID

    override fun replace(
        text: String,
        player: Player?,
    ): String = text
}
