package dev.roxandi.manimals.bridge.worldguard

import com.sk89q.worldedit.bukkit.BukkitAdapter
import com.sk89q.worldguard.WorldGuard
import com.sk89q.worldguard.bukkit.WorldGuardPlugin
import com.sk89q.worldguard.protection.flags.StateFlag
import com.sk89q.worldguard.protection.flags.registry.FlagConflictException
import org.bukkit.Location
import org.bukkit.entity.Player
import java.util.concurrent.ConcurrentHashMap

/** The calls of WorldGuard behind an interface, so that the provider is testable without the plugin. */
internal interface WorldGuardGlue {
    /** Gives WorldGuard the flags; they must be there before the plugin is enabled. */
    fun registerFlags(names: List<String>)

    /** Whether the flag allows its action at [location] for [player]; a flag that was not registered allows it. */
    fun allowed(
        flag: String,
        location: Location,
        player: Player?,
    ): Boolean

    /** The ids of the regions that cover [location]. */
    fun regions(location: Location): Set<String>
}

/**
 * The real API. WorldGuard is static and reaches the plugin that is not there in a unit test, so this class is
 * excluded from coverage in `gradle/coverage-thresholds.toml` and everything else of the bridge is tested.
 */
internal class BukkitWorldGuardGlue : WorldGuardGlue {
    private val flags = ConcurrentHashMap<String, StateFlag>()

    override fun registerFlags(names: List<String>) {
        val registry = WorldGuard.getInstance().flagRegistry
        names.forEach { name ->
            val flag = StateFlag(name, name != dev.roxandi.manimals.api.providers.ProtectionFlags.THEFT)
            try {
                registry.register(flag)
                flags[name] = flag
            } catch (_: FlagConflictException) {
                // A flag of the same name, such as one left by a reload, is used as it is.
                (registry.get(name) as? StateFlag)?.let { flags[name] = it }
            }
        }
    }

    override fun allowed(
        flag: String,
        location: Location,
        player: Player?,
    ): Boolean {
        val state = flags[flag] ?: return flag != dev.roxandi.manimals.api.providers.ProtectionFlags.THEFT
        val query =
            WorldGuard
                .getInstance()
                .platform.regionContainer
                .createQuery()
        val holder = player?.let { WorldGuardPlugin.inst().wrapPlayer(it) }
        return query.testState(BukkitAdapter.adapt(location), holder, state)
    }

    override fun regions(location: Location): Set<String> =
        WorldGuard
            .getInstance()
            .platform
            .regionContainer
            .createQuery()
            .getApplicableRegions(BukkitAdapter.adapt(location))
            .regions
            .mapTo(sortedSetOf()) { it.id }
}
