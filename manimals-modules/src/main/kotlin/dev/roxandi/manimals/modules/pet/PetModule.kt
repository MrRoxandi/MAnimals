package dev.roxandi.manimals.modules.pet

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Pet
import dev.roxandi.manimals.api.PetCommandFailure
import dev.roxandi.manimals.api.PetCommandResult
import dev.roxandi.manimals.api.PetCommands
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.modules.pet.config.petRules
import dev.roxandi.manimals.modules.pet.domain.PetRules
import dev.roxandi.manimals.modules.pet.domain.allowed
import dev.roxandi.manimals.modules.pet.domain.available
import dev.roxandi.manimals.modules.settings
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.plugin.Plugin
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Commands by trust, and `owner_join` and `owner_leave` for the animals of a player (R-TAME-06). */
@Suppress("TooManyFunctions")
public class PetModule(
    private val services: MAnimals,
    private val plugin: Plugin,
    private val dataFolder: Path? = null,
    private val log: (String) -> Unit = {},
    private val runAsync: (() -> Unit) -> Unit = { it() },
    private val onAnimal: (UUID, () -> Unit) -> Unit = { _, task -> task() },
) : AnimalModule,
    Pet,
    Listener {
    override val id: NamespacedId = NamespacedId.of("pet")
    override val requires: Set<NamespacedId> = setOf(NamespacedId.of("taming"), NamespacedId.of("ownership"))

    @Volatile
    private var rules = PetRules()

    @Volatile
    private var active = false

    private class Notice(
        val name: String,
        val actor: ActorSession?,
    )

    private val pending = ConcurrentHashMap<UUID, List<Notice>>()
    private val connections = ConcurrentHashMap<UUID, Any>()

    override fun onEnable(snapshot: ContentSnapshot) {
        readRules(snapshot)
        active = true
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun onReload(snapshot: ContentSnapshot) = readRules(snapshot)

    override fun onDisable() {
        active = false
        pending.clear()
        connections.clear()
        HandlerList.unregisterAll(this as Listener)
    }

    private fun live(animal: Animal): Animal? =
        if (active) {
            services.animals().loaded(animal.id)?.takeIf {
                it.profile.allows("pet") && it.species == animal.species && it.stage == animal.stage
            }
        } else {
            null
        }

    private fun manages(
        animal: Animal,
        player: UUID,
    ): Boolean = permitted(animal) && services.ownership()?.can(animal, player, AccessRights.MANAGE) == true

    private fun permitted(animal: Animal): Boolean {
        if (animal.profile.id == "legacy") return true
        val body = services.control().body(animal)
        return body != null && body.server.isOwnedByCurrentRegion(body) &&
            services.profiles()?.permits(animal.profile, ProfileAction.CHANGE, body.location) == true
    }

    override fun available(animal: Animal): Set<String> = commands(animal, null)

    override fun available(
        animal: Animal,
        player: UUID,
    ): Set<String> = commands(animal, player)

    @Suppress("ReturnCount")
    private fun commands(
        animal: Animal,
        player: UUID?,
    ): Set<String> {
        val current = live(animal) ?: return emptySet()
        val owner = services.taming()?.owner(current) ?: return emptySet()
        if (player != null && !manages(current, player)) return emptySet()
        return available(settings(current), trust(current)).filterTo(linkedSetOf()) {
            services.control().handlesPetCommand(current, it) &&
                (!personalHome(current, it) || services.homes()?.destination(current.id, player ?: owner) != null)
        }
    }

    private fun personalHome(
        animal: Animal,
        name: String,
    ) = name == PetCommands.HOME && animal.profile.id != "legacy"

    override fun command(
        animal: Animal,
        player: UUID,
        name: String,
    ): Boolean = submit(animal, player, name) is PetCommandResult.Accepted

    override fun submit(
        animal: Animal,
        player: UUID,
        name: String,
    ): PetCommandResult {
        val current = live(animal) ?: return PetCommandResult.Rejected(PetCommandFailure.UNAVAILABLE)
        val authorized = session(current, player)
        val owner = services.taming()?.owner(current)
        val settings = settings(current)
        val personal = personalHome(current, name)
        val home = if (personal) services.homes()?.destination(current.id, player) else null

        return when {
            owner == null || !manages(current, player) || !authorized() -> {
                PetCommandResult.Rejected(PetCommandFailure.DENIED)
            }

            name !in settings.thresholds -> {
                PetCommandResult.Rejected(PetCommandFailure.UNKNOWN)
            }

            !allowed(settings, name, trust(current)) -> {
                PetCommandResult.Rejected(PetCommandFailure.LOW_TRUST)
            }

            personal && home == null -> {
                PetCommandResult.Rejected(PetCommandFailure.UNAVAILABLE)
            }

            else -> {
                services.control().enqueuePetCommandFrom(current, name, player) {
                    (home == null || services.homes()?.destination(current.id, player) == home) &&
                        valid(current, owner, player, name) && authorized()
                }
            }
        }
    }

    private fun session(
        animal: Animal,
        account: UUID,
    ): () -> Boolean {
        val body = services.control().body(animal)
        if (body == null || !plugin.server.isOwnedByCurrentRegion(body)) return { false }
        val world = body.world.uid
        val connection = if (present(animal, account, world)) connections.computeIfAbsent(account) { Any() } else null
        val actor = services.identities()?.session(account)
        return {
            connection != null && actor?.current() != false && connections[account] === connection &&
                present(animal, account, world)
        }
    }

    private fun present(
        animal: Animal,
        account: UUID,
        world: UUID,
    ): Boolean {
        val server = plugin.server
        val player = server.getPlayer(account) ?: return false
        val body = services.control().body(animal)
        return body != null && server.isOwnedByCurrentRegion(player) && server.isOwnedByCurrentRegion(body) &&
            player.isOnline && player.isValid && !player.isDead && player.world.uid == world &&
            body.world.uid == world && player.hasPermission("manimals.animals")
    }

    private fun valid(
        current: Animal,
        owner: UUID,
        player: UUID,
        name: String,
    ): Boolean {
        val latest = live(current) ?: return false
        return latest.profile === current.profile && services.taming()?.owner(latest) == owner &&
            manages(latest, player) && allowed(settings(latest), name, trust(latest))
    }

    @EventHandler
    public fun joined(event: PlayerJoinEvent) = tell(event.player.uniqueId, "owner_join")

    @EventHandler
    public fun left(event: PlayerQuitEvent) {
        connections.remove(event.player.uniqueId)
        tell(event.player.uniqueId, "owner_leave")
    }

    // The loaded animals of the player hear that they came or went.
    private fun tell(
        owner: UUID,
        event: String,
    ) {
        val index = services.ownerIndex() ?: return
        // A quick reconnect must not dispatch its join before the previous leave.
        val notice = Notice(event, services.identities()?.session(owner))
        if (pending.compute(owner) { _, events -> events.orEmpty() + notice }?.size != 1) return
        runAsync {
            if (!active) return@runAsync
            val entries =
                runCatching { index.of(owner) }.getOrElse {
                    pending.remove(owner)
                    log("MAnimals: cannot notify pets: ${it.message}")
                    return@runAsync
                }
            val events = pending.remove(owner) ?: return@runAsync
            entries.forEach { entry ->
                onAnimal(entry.id) {
                    if (!active) return@onAnimal
                    val pet = services.animals().loaded(entry.id) ?: return@onAnimal
                    if (!pet.profile.allows("pet") || services.taming()?.owner(pet) != owner) return@onAnimal
                    events.forEach { if (it.actor?.allows(entry.id) != false) services.control().emit(pet, it.name) }
                }
            }
        }
    }

    private fun trust(animal: Animal): Double = services.taming()?.trust(animal) ?: 0.0

    private fun settings(animal: Animal): PetRules {
        val custom = animal.profile.commandTrust
        val base = rules
        return if (custom.isEmpty()) base else PetRules(base.thresholds + custom)
    }

    private fun readRules(snapshot: ContentSnapshot) {
        rules = petRules(snapshot.settings(dataFolder), log)
    }
}
