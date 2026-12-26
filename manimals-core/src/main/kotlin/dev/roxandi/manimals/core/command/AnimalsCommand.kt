package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.AccessRights
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.PetCommandResult
import dev.roxandi.manimals.api.ProfileAction
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.behavior.CommandTicket
import dev.roxandi.manimals.core.i18n.Localization
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Server
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.UUID
import kotlin.math.floor

/**
 * `/animals` for players: the list of their animals and `name`, `access`, `release` and `whistle` of one of them
 * (R-OWN-01, R-OWN-04). Managers can address a loaded animal by its full animal UUID for `command` and `store`.
 */
internal class AnimalsCommand(
    private val core: MAnimals,
    private val server: Server,
    private val store: (Animal, Player, (Boolean) -> Unit) -> Unit,
    private val lang: () -> Localization,
) {
    private fun text(
        key: String,
        sender: CommandSender,
        vararg values: Pair<String, String>,
    ): List<String> = listOf(lang().line(key, sender, values.toMap()))

    fun handle(
        sender: CommandSender,
        args: List<String>,
    ): List<String> {
        if (sender !is Player) return text("animals.playerOnly", sender)
        val ownership = core.ownership()
        return when (val state = ownership?.ownedState(sender.uniqueId)) {
            null -> {
                text("animals.off", sender)
            }

            OwnerRead.Loading -> {
                text("animals.loading", sender)
            }

            OwnerRead.Unavailable -> {
                text("animals.unavailable", sender)
            }

            is OwnerRead.Ready -> {
                val actor = core.identities()?.session(sender.uniqueId)
                val owned =
                    state.list.map { it.entry }.filter { it.owner == sender.uniqueId && actor?.allows(it.id) != false }
                if (args.isEmpty() || args[0].equals("list", ignoreCase = true)) {
                    list(sender, owned)
                } else {
                    one(sender, ownership, args, owned)
                }
            }
        }
    }

    private fun list(
        sender: Player,
        owned: List<OwnedAnimal>,
    ): List<String> {
        if (owned.isEmpty()) return text("animals.empty", sender)
        return owned.mapIndexed { index, entry ->
            lang().line(
                "animals.line",
                sender,
                mapOf(
                    "number" to (index + 1).toString(),
                    "name" to label(entry),
                    "x" to floor(entry.x).toInt().toString(),
                    "y" to floor(entry.y).toInt().toString(),
                    "z" to floor(entry.z).toInt().toString(),
                ),
            )
        }
    }

    @Suppress("CyclomaticComplexMethod", "ReturnCount")
    private fun one(
        sender: Player,
        ownership: Ownership,
        args: List<String>,
        owned: List<OwnedAnimal>,
    ): List<String> {
        val sub = args[0].lowercase()
        if (sub !in SUBS || args.size < 2) return text("animals.usage", sender)
        if (sub == "command" || sub == "store") return manage(sender, args, owned)
        if (sub in HOME) return home(sender, args, owned)
        val entry = pick(owned, args[1]) ?: return text("animals.notOwned", sender)
        val name = label(entry)
        if (sub == "whistle") {
            val actor = core.identities()?.session(sender.uniqueId)
            ownership.recall(entry.id, sender) { result ->
                if (actor?.allows(entry.id) == false) return@recall
                val key =
                    when (result) {
                        RecallResult.RECALLED -> "animals.called"
                        RecallResult.FAILED -> "animals.callFailed"
                        else -> "animals.recall.${result.name.lowercase()}"
                    }
                val line = lang().line(key, sender, mapOf("name" to name))
                sender.sendMessage(MiniMessage.miniMessage().deserialize(line))
            }
            return emptyList()
        }
        val animal = core.animals().loaded(entry.id) ?: return text("animals.notLoaded", sender)
        if (core.taming()?.owner(animal) != sender.uniqueId) return text("animals.notOwned", sender)
        if (core.companions()?.changing(animal.id) == true) return text("pets.busy", sender)
        if (!core.permitted(animal, sender)) return text("ownership.denied", sender)
        val rest = args.drop(2)
        return when (sub) {
            "equip" -> {
                equip(sender, animal, name)
            }

            "unequip" -> {
                text(
                    if (core.cosmetics()?.unequip(animal, sender, rest.firstOrNull().orEmpty()) == true) {
                        "animals.unequipped"
                    } else {
                        "animals.failed"
                    },
                    sender,
                    "name" to name,
                )
            }

            "skin" -> {
                skin(sender, animal, rest.firstOrNull(), name)
            }

            "release" -> {
                text(
                    if (ownership.release(animal)) "animals.released" else "animals.failed",
                    sender,
                    "name" to name,
                )
            }

            "name" -> {
                rename(sender, ownership, animal, rest, name)
            }

            else -> {
                access(sender, ownership, animal, rest, name)
            }
        }
    }

    @Suppress("ReturnCount")
    private fun home(
        sender: Player,
        args: List<String>,
        owned: List<OwnedAnimal>,
    ): List<String> {
        if (args.size != 2) return text("animals.usage", sender)
        val sub = args[0].lowercase()
        val id = fullId(args[1])
        val entry =
            (if (id == null) pick(owned, args[1]) else owned.find { it.id == id })
                ?: return text("animals.notOwned", sender)
        val animal = core.animals().loaded(entry.id) ?: return text("animals.notLoaded", sender)
        if (core.taming()?.owner(animal) != sender.uniqueId) return text("animals.notOwned", sender)
        val homes = core.homes() ?: return text("animals.off", sender)
        val ok = if (sub == "sethome") homes.set(animal.id, sender) else homes.clear(animal.id, sender)
        return text(if (ok) "animals.$sub" else "animals.homeFailed", sender, "name" to label(entry))
    }

    @Suppress("ReturnCount")
    private fun manage(
        sender: Player,
        args: List<String>,
        owned: List<OwnedAnimal>,
    ): List<String> {
        val key = args[1]
        val id = fullId(key)
        val entry = if (id == null) pick(owned, key) else null
        val target = id ?: entry?.id ?: return text("animals.notOwned", sender)
        val animal =
            core.animals().loaded(target)
                ?: return text(if (entry == null) "animals.notOwned" else "animals.notLoaded", sender)
        if (!core.managedBy(animal, sender.uniqueId, entry)) return text("animals.notOwned", sender)
        val name = entry?.let(::label) ?: animal.species.path
        if (args[0].equals("command", ignoreCase = true)) {
            return order(sender, animal, args.getOrNull(2).orEmpty(), name)
        }
        if (!core.permitted(animal, sender, delegated = true)) return text("ownership.denied", sender)
        if (core.storage() == null) return text("animals.failed", sender)
        store(animal, sender) { stored ->
            val key = if (stored) "animals.stored" else "animals.failed"
            val line = lang().line(key, sender, mapOf("name" to name))
            sender.sendMessage(MiniMessage.miniMessage().deserialize(line))
        }
        return emptyList()
    }

    private fun equip(
        sender: Player,
        animal: Animal,
        name: String,
    ): List<String> {
        val cosmetics = core.cosmetics() ?: return text("animals.off", sender)
        val reason = cosmetics.equip(animal, sender, sender.inventory.itemInMainHand)
        return if (reason == null) {
            text("animals.equipped", sender, "name" to name)
        } else {
            text("animals.cosmetic.$reason", sender, "name" to name)
        }
    }

    @Suppress("ReturnCount")
    private fun skin(
        sender: Player,
        animal: Animal,
        skin: String?,
        name: String,
    ): List<String> {
        val skins = core.skins() ?: return text("animals.off", sender)
        if (skin == null) {
            return text(
                "animals.skins",
                sender,
                "name" to name,
                "list" to skins.available(animal, sender).joinToString(),
            )
        }
        val reason = skins.set(animal, sender, skin.takeUnless { it == "none" })
        return if (reason == null) {
            text("animals.skinned", sender, "name" to name)
        } else {
            text("animals.skin.$reason", sender, "name" to name)
        }
    }

    @Suppress("ReturnCount")
    private fun order(
        sender: Player,
        animal: Animal,
        order: String,
        name: String,
    ): List<String> {
        val pet = core.pet() ?: return text("animals.off", sender)
        if (order.isBlank()) {
            val list = pet.available(animal, sender.uniqueId)
            val key = if (list.isEmpty()) "animals.noCommands" else "animals.commands"
            return text(key, sender, "name" to name, "list" to list.joinToString())
        }
        val owner = core.taming()?.owner(animal)
        val key =
            core.submitOrder(sender, animal, order.lowercase()) {
                val live = core.animals().loaded(animal.id)
                live?.profile === animal.profile && core.taming()?.owner(live) == owner &&
                    core.ownership()?.can(live, sender.uniqueId, AccessRights.MANAGE) == true
            }
        return text(
            key,
            sender,
            "name" to name,
            "command" to order,
        )
    }

    private fun rename(
        sender: Player,
        ownership: Ownership,
        animal: Animal,
        rest: List<String>,
        name: String,
    ): List<String> {
        val ok = ownership.rename(animal, rest.joinToString(" ").ifBlank { null })
        return text(if (ok) "animals.renamed" else "animals.failed", sender, "name" to name)
    }

    @Suppress("ReturnCount")
    private fun access(
        sender: Player,
        ownership: Ownership,
        animal: Animal,
        rest: List<String>,
        name: String,
    ): List<String> {
        when (rest.firstOrNull()?.lowercase()) {
            null, "list" -> {
                return ownership
                    .access(animal)
                    .map { (player, rights) ->
                        lang().line(
                            "animals.accessLine",
                            sender,
                            mapOf(
                                "player" to (server.getOfflinePlayer(player).name ?: player.toString()),
                                "rights" to rights.joinToString(),
                            ),
                        )
                    }.ifEmpty { text("animals.noAccess", sender, "name" to name) }
            }

            "add" -> {
                val target =
                    rest.getOrNull(1)?.let { server.getOfflinePlayerIfCached(it) }
                        ?: return text("animals.noPlayer", sender)
                val rights = rest.drop(2).toSet().ifEmpty { setOf(AccessRights.FEED) }
                return text(
                    if (ownership.grant(animal, target.uniqueId, rights)) "animals.granted" else "animals.failed",
                    sender,
                    "name" to name,
                )
            }

            "remove" -> {
                val target =
                    rest.getOrNull(1)?.let { server.getOfflinePlayerIfCached(it) }
                        ?: return text("animals.noPlayer", sender)
                return text(
                    if (ownership.revoke(animal, target.uniqueId)) "animals.revoked" else "animals.failed",
                    sender,
                    "name" to name,
                )
            }
        }
        return text("animals.usage", sender)
    }

    private companion object {
        val HOME = setOf("sethome", "unsethome")
        val SUBS = HOME + setOf("name", "access", "release", "whistle", "store", "command", "equip", "unequip", "skin")
    }
}

private fun MAnimals.managedBy(
    animal: Animal,
    player: UUID,
    entry: OwnedAnimal?,
): Boolean {
    // Wild animals have no manager. Only an explicit UUID can address another owner's animal.
    val owner = taming()?.owner(animal) ?: return false
    return (entry == null || owner == player) && ownership()?.can(animal, player, AccessRights.MANAGE) == true
}

private fun MAnimals.permitted(
    animal: Animal,
    player: Player,
    delegated: Boolean = false,
): Boolean {
    if (animal.profile.id == "legacy") return true
    val session = identities()?.session(player.uniqueId)
    val body = control().body(animal)
    return body != null && player.server.isOwnedByCurrentRegion(body) && body.world == player.world &&
        profiles()?.permits(animal.profile, ProfileAction.CHANGE, body.location) == true &&
        companions()?.changing(animal.id) != true &&
        if (delegated) {
            session?.allows(animal.id, AccessRights.MANAGE) == true
        } else {
            taming()?.owner(animal) == player.uniqueId && session?.allows(animal.id) == true
        }
}

/** Shared text and inventory admission; [current] guards the final reply on the player's thread. */
public fun MAnimals.submitOrder(
    player: Player,
    animal: Animal,
    order: String,
    current: () -> Boolean,
): String {
    val actor = identities()?.session(player.uniqueId)
    if (!permitted(animal, player, delegated = true)) return "ownership.denied"
    val result = pet()?.submit(animal, player.uniqueId, order)
    if (result is CommandTicket && this is MAnimalsCore) {
        result.finished.thenAccept { execution ->
            scheduler.runOnEntityLater(player, 1) {
                val online = player.isOnline && player.isValid && player.server.getPlayer(player.uniqueId) === player
                val authorized = actor?.current() != false && player.hasPermission("manimals.animals")
                if (online && authorized && current()) {
                    val line = localization.line("collection.${execution.name.lowercase()}", player)
                    player.sendMessage(MiniMessage.miniMessage().deserialize(line))
                }
            }
        }
    }
    return when (result) {
        is PetCommandResult.Accepted -> "animals.command.queued"
        is PetCommandResult.Rejected -> "animals.command.${result.reason.name.lowercase()}"
        null -> "animals.off"
    }
}

private fun pick(
    owned: List<OwnedAnimal>,
    key: String,
): OwnedAnimal? =
    when (val id = fullId(key)) {
        null -> key.toIntOrNull()?.let { owned.getOrNull(it - 1) } ?: owned.firstOrNull { it.name.equals(key, true) }
        else -> owned.find { it.id == id }
    }

private fun label(entry: OwnedAnimal): String = entry.name ?: entry.species.path

private const val UUID_LENGTH = 36

private fun fullId(key: String): UUID? {
    if (key.length != UUID_LENGTH) return null
    val id = runCatching { UUID.fromString(key) }.getOrNull()
    return id?.takeIf { it.toString().equals(key, ignoreCase = true) }
}
