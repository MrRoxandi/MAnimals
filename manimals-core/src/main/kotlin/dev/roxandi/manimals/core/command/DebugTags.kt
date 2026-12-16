package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.behavior.local
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.scheduler.nearby
import dev.roxandi.manimals.core.scheduler.ownsSightLine
import dev.roxandi.manimals.core.scheduler.regionized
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
    private val create: (Entity) -> TagDisplay = { floatingText(it, scheduler) },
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
            if (body == null) {
                if (tags.remove(id, display)) display.remove()
                return@forEach
            }
            scheduler.runOnEntity(body) {
                if (tags[id] !== display) return@runOnEntity
                val text = if (body.isValid && display.isValid) lines(body) else null
                if (text == null) {
                    if (tags.remove(id, display)) display.remove()
                } else {
                    display.move(body.location.add(0.0, body.height + TAG_RISE, 0.0))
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
    private val create: (Entity) -> TagDisplay = { floatingText(it, scheduler) },
) {
    private class Plate(
        val display: TagDisplay,
        val seen: Long,
    )

    private val plates = ConcurrentHashMap<UUID, Plate>()

    @Volatile
    private var generation = 0L

    /**
     * Shows the plate of every animal a sneaking player stands near and takes the rest away; call it on the server
     * thread. The plate itself is built and moved on the thread of its animal.
     */
    fun tick() {
        val pass = ++generation
        val reach = radius()
        server.onlinePlayers.forEach { player ->
            scheduler.runOnEntity(player) {
                if (pass != generation || !player.isSneaking) return@runOnEntity
                player.nearby(reach).forEach body@{ entity ->
                    if (!entity.local() || !entity.isValid || isDebug(entity)) return@body
                    val text = rows(entity) ?: return@body
                    if (player.ownsSightLine(entity) && player.hasLineOfSight(entity)) show(entity, text, pass)
                }
            }
        }
        // Region callbacks finish after this method returns. Expire only completed passes there.
        val oldest = if (regionized) pass - 1 else pass
        expire(oldest)
    }

    private fun expire(oldest: Long) {
        plates.forEach { (id, plate) ->
            if (plate.seen < oldest && plates.remove(id, plate)) plate.display.remove()
        }
    }

    private fun show(
        entity: Entity,
        text: List<String>,
        pass: Long,
    ) {
        val id = entity.uniqueId
        val plate = plates[id]
        if (plate?.seen == pass || pass != generation) return
        val display =
            if (plate != null && plate.display.isValid) {
                plate.display
            } else {
                plate?.display?.remove()
                create(entity)
            }
        plates[id] = Plate(display, pass)
        display.move(entity.location.add(0.0, entity.height + TAG_RISE, 0.0))
        display.text(text)
    }

    /** Takes every plate away; the plugin stops or the nameplate is switched off. */
    fun removeAll() {
        generation++
        plates.values.forEach { it.display.remove() }
        plates.clear()
    }
}

private fun floatingText(
    entity: Entity,
    scheduler: AnimalScheduler,
): TagDisplay {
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
        override val isValid: Boolean get() = display.local() && display.isValid

        override fun text(lines: List<String>) {
            scheduler.runOnEntity(display) { display.text(Component.text(lines.joinToString("\n"))) }
        }

        override fun move(to: Location) {
            scheduler.runOnEntity(display) {
                if (regionized) display.teleportAsync(to) else display.teleport(to)
            }
        }

        override fun remove() {
            if (display.local()) display.remove() else scheduler.runOnEntity(display) { display.remove() }
        }
    }
}
