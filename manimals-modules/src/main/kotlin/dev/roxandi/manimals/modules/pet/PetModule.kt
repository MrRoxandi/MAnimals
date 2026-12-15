package dev.roxandi.manimals.modules.pet

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Pet
import dev.roxandi.manimals.modules.pet.config.petRules
import dev.roxandi.manimals.modules.pet.domain.PetRules
import dev.roxandi.manimals.modules.pet.domain.allowed
import dev.roxandi.manimals.modules.pet.domain.available
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.YamlLoader
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/** Commands by trust, and `owner_join` and `owner_leave` for the animals of a player (R-TAME-06). */
public class PetModule(
    private val services: MAnimals,
    private val plugin: Plugin,
    private val dataFolder: Path? = null,
    private val log: (String) -> Unit = {},
) : AnimalModule,
    Pet,
    Listener {
    override val id: NamespacedId = NamespacedId.of("pet")
    override val requires: Set<NamespacedId> = setOf(NamespacedId.of("taming"), NamespacedId.of("ownership"))

    @Volatile
    private var rules = PetRules()

    override fun onEnable(snapshot: ContentSnapshot) {
        readRules()
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onReload(snapshot: ContentSnapshot) = readRules()

    override fun onDisable() = HandlerList.unregisterAll(this as Listener)

    override fun available(animal: Animal): Set<String> = available(rules, trust(animal))

    override fun command(
        animal: Animal,
        player: UUID,
        name: String,
    ): Boolean {
        val may = services.ownership()?.can(animal, player, AccessRights.MANAGE) == true
        if (!may || !allowed(rules, name, trust(animal))) return false
        services.control().emit(animal, "command", mapOf("name" to name))
        return true
    }

    @EventHandler
    public fun joined(event: PlayerJoinEvent) = tell(event.player.uniqueId, "owner_join")

    @EventHandler
    public fun left(event: PlayerQuitEvent) = tell(event.player.uniqueId, "owner_leave")

    // The loaded animals of the player hear that they came or went.
    private fun tell(
        owner: UUID,
        event: String,
    ) {
        services.ownerIndex()?.of(owner)?.forEach { entry ->
            plugin.server
                .getEntity(entry.id)
                ?.let(services.animals()::get)
                ?.let { services.control().emit(it, event) }
        }
    }

    private fun trust(animal: Animal): Double = services.taming()?.trust(animal) ?: 0.0

    private fun readRules() {
        val text = dataFolder?.resolve("config.yml")?.takeIf(Files::isRegularFile)?.let(Files::readString)
        rules = petRules(text?.let { YamlLoader.load("config.yml", it).root as? MapNode }, log)
    }
}
