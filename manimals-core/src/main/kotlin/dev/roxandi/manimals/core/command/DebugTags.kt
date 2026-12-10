package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Server
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.TextDisplay
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// How far above the body the tag floats, in blocks.
private const val TAG_RISE = 0.5

/** One floating text of [DebugTags]; the test replaces the [TextDisplay] with a fake. */
internal interface TagDisplay {
    val isValid: Boolean

    fun text(lines: List<String>)

    fun move(to: Location)

    fun remove()
}

/**
 * The floating text of `/ma debug tag`: one temporary [TextDisplay] above an animal, updated with its regions,
 * emotions and the scores of its last choice. The display is not saved with the world.
 */
internal class DebugTags(
    private val server: Server,
    private val scheduler: AnimalScheduler,
    private val lines: (Entity) -> List<String>?,
    private val create: (Entity) -> TagDisplay = ::floatingText,
) {
    private val tags = ConcurrentHashMap<UUID, TagDisplay>()

    /** Turns the tag of [entity] on or off; true when it is on now. */
    fun toggle(entity: Entity): Boolean {
        tags.remove(entity.uniqueId)?.let {
            it.remove()
            return false
        }
        val display = create(entity)
        display.text(lines(entity).orEmpty())
        tags[entity.uniqueId] = display
        return true
    }

    /** Whether the debug tag of [entity] is on; the nameplate gives way to it. */
    fun isOn(entity: Entity): Boolean = tags.containsKey(entity.uniqueId)

    /** Refreshes every tag on the thread of its animal; call it on the server thread. */
    fun tick() {
        tags.forEach { (id, display) ->
            val body = server.getEntity(id)
            if (body == null || !body.isValid || !display.isValid) {
                display.remove()
                tags.remove(id)
                return@forEach
            }
            scheduler.runOnEntity(body) {
                if (tags[id] !== display) return@runOnEntity
                display.move(body.location.add(0.0, body.height + TAG_RISE, 0.0))
                val text = lines(body)
                if (text == null) {
                    display.remove()
                    tags.remove(id)
                } else {
                    display.text(text)
                }
            }
        }
    }

    /** Takes every tag away; the plugin stops. */
    fun removeAll() {
        tags.values.forEach(TagDisplay::remove)
        tags.clear()
    }
}

/**
 * The nameplate of P2-08: the name of an animal, the icon of its mood and the bar of its hunger above the animal, for
 * a player who stands [radius] blocks away and sneaks. It shares [TagDisplay] and the floating [TextDisplay] with
 * [DebugTags], so there is one kind of display in the plugin; an animal the debug tag is on for keeps that tag only.
 */
internal class Nameplates(
    private val server: Server,
    private val scheduler: AnimalScheduler,
    private val radius: () -> Double,
    private val rows: (Entity) -> List<String>?,
    private val isDebug: (Entity) -> Boolean,
    private val create: (Entity) -> TagDisplay = ::floatingText,
) {
    private val plates = ConcurrentHashMap<UUID, TagDisplay>()

    /**
     * Shows the plate of every animal a sneaking player stands near and takes the rest away; call it on the server
     * thread. The plate itself is built and moved on the thread of its animal.
     */
    fun tick() {
        val wanted = wanted()
        plates.keys
            .toList()
            .filter { it !in wanted }
            .forEach { id -> plates.remove(id)?.remove() }
        wanted.forEach { (id, seen) ->
            val (body, text) = seen
            val plate = plates[id]
            scheduler.runOnEntity(body) {
                if (plates[id] !== plate && plate != null) return@runOnEntity
                if (plate != null && (!body.isValid || !plate.isValid)) {
                    plate.remove()
                    plates.remove(id)
                    return@runOnEntity
                }
                val display = plate ?: create(body).also { plates[id] = it }
                display.move(body.location.add(0.0, body.height + TAG_RISE, 0.0))
                display.text(text)
            }
        }
    }

    /** Takes every plate away; the plugin stops or the nameplate is switched off. */
    fun removeAll() {
        plates.values.forEach(TagDisplay::remove)
        plates.clear()
    }

    // The animals a sneaking player stands near, with a line of sight and without the debug tag, and their rows, which
    // are built once for the check and the plate alike.
    private fun wanted(): Map<UUID, Pair<Entity, List<String>>> {
        val reach = radius()
        val result = HashMap<UUID, Pair<Entity, List<String>>>()
        server.onlinePlayers.forEach { player ->
            if (!player.isSneaking) return@forEach
            val bodies = player.getNearbyEntities(reach, reach, reach)
            bodies.forEach body@{ entity ->
                if (isDebug(entity)) return@body
                val text = rows(entity) ?: return@body
                if (!player.hasLineOfSight(entity)) return@body
                result[entity.uniqueId] = entity to text
            }
        }
        return result
    }
}

private fun floatingText(entity: Entity): TagDisplay {
    val display =
        entity.world.spawn(
            entity.location.clone().add(0.0, entity.height + TAG_RISE, 0.0),
            TextDisplay::class.java,
        ) {
            it.billboard = Display.Billboard.CENTER
            @Suppress("DEPRECATION")
            it.isPersistent = false
        }
    return object : TagDisplay {
        override val isValid: Boolean get() = display.isValid

        override fun text(lines: List<String>) {
            display.text(Component.text(lines.joinToString("\n")))
        }

        override fun move(to: Location) {
            display.teleport(to)
        }

        override fun remove() {
            display.remove()
        }
    }
}
