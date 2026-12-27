package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.CompanionSection
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.MAnimalsCore
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Mob
import org.bukkit.persistence.PersistentDataAdapterContext
import java.util.UUID

/** Unspawned Paper entities, with the same native serialization used by the storage saddle. */
@Suppress("DEPRECATION")
public interface CompanionBodies {
    public fun create(
        at: Location,
        type: Class<out Entity>,
    ): Mob = at.world.createEntity(at, type) as Mob

    public fun save(body: Mob): ByteArray = Bukkit.getUnsafe().serializeEntity(body)

    public fun load(
        data: ByteArray,
        at: Location,
    ): Mob = Bukkit.getUnsafe().deserializeEntity(data, at.world) as Mob

    public fun place(
        body: Mob,
        at: Location,
    ): Boolean = body.spawnAt(at)
}

internal class Assignment(
    val core: MAnimalsCore,
    val previous: UUID?,
    val owner: UUID,
    val profile: AnimalProfile,
) {
    fun apply(
        source: Individual,
        body: Mob,
    ): Individual? {
        val context = body.persistentDataContainer.adapterContext
        var data = source.copy(profile = profile)
        for (name in listOf("taming", "ownership")) {
            val codec = core.registries.moduleData.get(NamespacedId.of(name)) as? CompanionSection<*>
            data = codec?.let { assign(data, context, it) } ?: return null
        }
        return data
    }

    private fun <T : Any> assign(
        data: Individual,
        context: PersistentDataAdapterContext,
        codec: CompanionSection<T>,
    ): Individual? {
        val value = codec.assign(data.read(codec), previous, owner, profile.startTrust ?: 0.0, core.gameTick())
        return value?.let { data.with(codec, it, context) }
    }
}
