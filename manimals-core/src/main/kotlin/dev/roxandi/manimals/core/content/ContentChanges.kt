package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile

private const val POLL_TICKS = 20L

/** Wait for two matching scans, so a save via rename or a burst of writes triggers one reload. */
internal class ContentChanges(
    private val root: Path,
) {
    private var last = scan()
    private var applied = last

    fun changed(): Boolean {
        val next = scan()
        val stable = next == last && next != applied
        last = next
        if (stable) applied = next
        return stable
    }

    private fun scan(): Map<Path, Pair<FileTime, Long>> =
        buildMap {
            fun record(file: Path) {
                if (file.extension in setOf("yml", "yaml") && file.isRegularFile()) {
                    put(file, Files.getLastModifiedTime(file) to Files.size(file))
                }
            }
            record(root.resolve("config.yml"))
            record(root.resolve("curves.yml"))
            for (name in CONTENT_CATEGORIES + listOf("packs", "menus", "worlds", "presets", "modules")) {
                val directory = root.resolve(name)
                if (directory.isDirectory()) {
                    try {
                        Files.walk(directory).use { it.forEach(::record) }
                    } catch (e: UncheckedIOException) {
                        throw IOException(e.message, e)
                    }
                }
            }
        }
}

internal class DevMode(
    private val root: Path,
    private val scheduler: AnimalScheduler,
    private val log: (String) -> Unit,
) {
    private var watcher: ContentChanges? = null
    private var scanning = false
    private var started = false

    fun configure(
        enabled: Boolean,
        reload: () -> Unit,
    ) {
        watcher =
            try {
                if (enabled) ContentChanges(root) else null
            } catch (e: IOException) {
                log("MAnimals dev-mode: ${e.message}")
                null
            }
        if (!enabled || started) return
        started = true
        scheduler.runGlobalRepeating(POLL_TICKS) {
            val current = watcher
            if (current != null && !scanning) scan(current, reload)
        }
    }

    private fun scan(
        current: ContentChanges,
        reload: () -> Unit,
    ) {
        scanning = true
        scheduler.runAsync {
            val changed =
                try {
                    current.changed()
                } catch (e: IOException) {
                    log("MAnimals dev-mode: ${e.message}")
                    false
                }
            scheduler.runGlobal {
                scanning = false
                if (changed && watcher === current) reload()
            }
        }
    }
}
