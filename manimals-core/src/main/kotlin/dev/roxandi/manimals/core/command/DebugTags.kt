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
