package dev.roxandi.manimals.core.time

import dev.roxandi.manimals.engine.config.TimeUnit
import dev.roxandi.manimals.engine.time.GameClock
import org.bukkit.World
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.createParentDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * The clock of real time, in ticks of 20 per second. It is used where the game time does not matter, such as a
 * benchmark; animal ages and needs run on [ServerGameClock].
 */
public class SystemClock : GameClock {
    private val ticksPerSecond: Long = TimeUnit.SECOND.ticks

    public override val tick: Long
        get() = System.currentTimeMillis() * ticksPerSecond / MILLIS_PER_SECOND

    private companion object {
        private const val MILLIS_PER_SECOND: Long = 1_000
    }
}

/** The clock of the tick budget: nanoseconds, which only measure how long something took. */
public fun interface NanoClock {
    public fun nanos(): Long
}

/** The clock of the real machine, for the tick budget. */
public class SystemNanoClock : NanoClock {
    public override fun nanos(): Long = System.nanoTime()
}

/**
 * The game clock of the server: it counts the ticks the server has actually run, so an animal does not age while the
 * server is off. The tick loop calls [advance] once per server tick; [timeScale] speeds the game time up or stops it.
 */
public class ServerGameClock : GameClock {
    @Volatile
    private var current: Long = 0

    @Volatile
    private var speed: Double = 1.0

    // The part of a tick that a fractional speed left for the next server tick.
    private var carried: Double = 0.0

    public override val tick: Long get() = current

    /** How many game ticks one server tick gives; 1 by default, 0 stops the game time. */
    public val timeScale: Double get() = speed

    /** Sets [timeScale]; a negative or infinite speed is refused. */
    public fun timeScale(value: Double) {
        require(value.isFinite() && value >= 0) { "a time scale is a finite number from 0" }
        speed = value
        carried = 0.0
    }

    /** Moves the clock forward by [ticks] server ticks, not scaled; used to restore the saved time. */
    public fun advance(ticks: Long) {
        require(ticks >= 0) { "a clock does not run backwards" }
        current += ticks
    }

    /** One server tick at the current [timeScale]. */
    public fun advance() {
        carried += speed
        val whole = carried.toLong()
        carried -= whole
        current += whole
    }
}

/**
 * Keeps the game time between restarts in a small file. A file that cannot be read is reported and never written
 * over, so the owner can repair it.
 */
public class ClockFile(
    private val path: Path,
    private val log: (String) -> Unit,
) {
    private var writable = true

    /** The saved tick; 0 when there is none yet. */
    public fun load(): Long {
        if (Files.notExists(path)) return 0
        val tick =
            try {
                path
                    .readText()
                    .trim()
                    .toLongOrNull()
                    ?.takeIf { it >= 0 }
            } catch (e: IOException) {
                log("MAnimals: cannot read $path: ${e.message}")
                null
            }
        if (tick == null) {
            writable = false
            log("MAnimals: $path has no valid game time; it starts from 0 and is not saved until the file is fixed")
        }
        return tick ?: 0
    }

    /** Replaces the file in one step, so a crash leaves the old value or the new one. */
    public fun save(tick: Long) {
        if (!writable) return
        try {
            path.createParentDirectories()
            val temporary = path.resolveSibling("${path.fileName}.tmp")
            temporary.writeText(tick.toString())
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            log("MAnimals: cannot save $path: ${e.message}")
        }
    }
}

/** The time of the day of [world], 0 until 24000. */
internal fun dayTime(world: World): Long = world.time
