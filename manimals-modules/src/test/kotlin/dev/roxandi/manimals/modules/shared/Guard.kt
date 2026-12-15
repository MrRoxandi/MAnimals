package dev.roxandi.manimals.modules.shared

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.ProtectionProvider
import org.bukkit.Location
import org.bukkit.entity.Player

/** A protection provider that denies the flags it is given. */
internal class Guard(
    val denied: MutableSet<String> = mutableSetOf(),
) : ProtectionProvider {
    override val id: NamespacedId = NamespacedId.of("guard")

    override fun allowed(
        flag: String,
        location: Location,
        player: Player?,
    ): Boolean = flag !in denied

    override fun regions(location: Location): Set<String> = setOf("farm")
}
