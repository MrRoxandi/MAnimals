package dev.roxandi.manimals.bridge.worldguard

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import org.bukkit.Location
import org.bukkit.entity.Player

/** What the regions of WorldGuard allow to the animals (R-BRG-04). */
internal class WorldGuardProvider(
    private val glue: WorldGuardGlue,
) : ProtectionProvider {
    override val id: NamespacedId = NamespacedId.of("worldguard")

    override fun allowed(
        flag: String,
        location: Location,
        player: Player?,
    ): Boolean = flag !in ProtectionFlags.ALL || glue.allowed(flag, location, player)

    override fun regions(location: Location): Set<String> = glue.regions(location)
}
