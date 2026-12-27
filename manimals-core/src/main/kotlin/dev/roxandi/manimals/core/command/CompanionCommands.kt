package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.CompanionRead
import dev.roxandi.manimals.api.CompanionResult
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.CoreCompanions
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Server
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.CompletionStage

private val ACTIONS = setOf("pets", "starter", "grant", "adopt", "activate", "dismiss", "recall", "transfer")
private const val DEFAULT_PROFILE = "companion"
private const val ID_LENGTH = 36

internal class CompanionCommands(
    private val core: MAnimalsCore,
    private val server: Server,
) {
    fun handle(
        sender: CommandSender,
        args: List<String>,
    ): List<String>? {
        val action = args.firstOrNull()?.lowercase()?.takeIf { it in ACTIONS } ?: return null
        val pets = core.companionService
        val error =
            when {
                pets == null -> "animals.unavailable"
                !sender.hasPermission("manimals.animals") -> "ownership.denied"
                action == "grant" -> grant(pets, sender, args)
                sender !is Player -> "animals.playerOnly"
                action == "pets" -> list(pets, sender)
                else -> act(pets, sender, action, args)
            }
        return if (error == null) emptyList() else listOf(core.localization.line(error, sender))
    }

    @Suppress("ReturnCount")
    private fun grant(
        pets: CoreCompanions,
        sender: CommandSender,
        args: List<String>,
    ): String? {
        if (!sender.hasPermission("manimals.admin.grant")) return "ownership.denied"
        val target = args.getOrNull(1)?.let(server::getPlayerExact) ?: return "animals.noPlayer"
        val name = args.getOrNull(2) ?: return "pets.usage"
        val species = NamespacedId.parse(if (':' in name) name else "manimals:$name") ?: return "pets.usage"
        val key = args.getOrNull(3) ?: return "pets.usage"
        val profile = args.getOrNull(4) ?: DEFAULT_PROFILE
        val actor = (sender as? Player)?.let { pets.identities.session(it.uniqueId) }
        val stage =
            pets.grantIf(target, species, profile, "admin:$key") {
                val current = sender !is Player || (sender.isOnline && server.getPlayer(sender.uniqueId) === sender)
                current && sender.hasPermission("manimals.animals") &&
                    sender.hasPermission("manimals.admin.grant") && actor?.current() != false
            }
        report(sender, actor, stage, "manimals.admin.grant")
        return null
    }

    private fun list(
        pets: CoreCompanions,
        player: Player,
    ): String? {
        val actor = pets.identities.session(player.uniqueId)
        actor.companions().thenAccept { result ->
            deliver(player) {
                if (!actor.current() || !player.hasPermission("manimals.animals")) return@deliver
                if (result !is CompanionRead.Ready) {
                    send(player, "animals.unavailable")
                } else if (result.entries.isEmpty()) {
                    send(player, "pets.empty")
                } else {
                    result.entries.forEach {
                        if (!actor.allows(it)) return@forEach
                        send(
                            player,
                            "pets.line",
                            "id" to it.id.toString(),
                            "species" to it.species.value,
                            "status" to core.localization.line("collection.${it.status.name.lowercase()}", player),
                        )
                    }
                }
            }
        }
        return null
    }

    @Suppress("ReturnCount")
    private fun act(
        pets: CoreCompanions,
        player: Player,
        action: String,
        args: List<String>,
    ): String? {
        val actor = pets.identities.session(player.uniqueId)
        if (action == "starter") {
            if (!player.hasPermission("manimals.starter")) return "ownership.denied"
            val stage =
                pets.grantIf(player, NamespacedId.of("cat"), DEFAULT_PROFILE, "starter:${player.uniqueId}") {
                    player.hasPermission("manimals.starter") && player.hasPermission("manimals.animals")
                }
            report(player, actor, stage, "manimals.starter")
            return null
        }
        val raw = args.getOrNull(1)?.takeIf { it.length == ID_LENGTH } ?: return "pets.usage"
        val id = runCatching { UUID.fromString(raw) }.getOrNull() ?: return "pets.usage"
        val result =
            when (action) {
                "activate" -> {
                    pets.activate(player, id)
                }

                "dismiss" -> {
                    pets.dismiss(player, id)
                }

                "adopt" -> {
                    pets.adopt(player, id, DEFAULT_PROFILE)
                }

                "recall" -> {
                    pets.recall(player, id)
                }

                else -> {
                    val target = args.getOrNull(2)?.let(server::getPlayerExact) ?: return "animals.noPlayer"
                    pets.transfer(player, id, target)
                }
            }
        report(player, actor, result)
        return null
    }

    private fun report(
        sender: CommandSender,
        actor: ActorSession?,
        stage: CompletionStage<CompanionResult>,
        permission: String = "manimals.animals",
    ) {
        stage.thenAccept { result ->
            deliver(sender) {
                if (actor?.current() == false || !sender.hasPermission(permission)) return@deliver
                if (permission != "manimals.animals" && !sender.hasPermission("manimals.animals")) return@deliver
                val recall = result.recall
                val key =
                    when (recall) {
                        null, RecallResult.RECALLED -> "pets.${result.outcome.name.lowercase()}"
                        RecallResult.FAILED -> "animals.callFailed"
                        else -> "animals.recall.${recall.name.lowercase()}"
                    }
                send(sender, key, "id" to result.id.toString(), "name" to result.id.toString())
            }
        }
    }

    private fun deliver(
        sender: CommandSender,
        send: () -> Unit,
    ) {
        if (sender is Player) {
            core.scheduler.runOnEntity(sender) {
                if (sender.isOnline && server.getPlayer(sender.uniqueId) === sender) send()
            }
        } else {
            core.scheduler.runGlobal(send)
        }
    }

    private fun send(
        sender: CommandSender,
        key: String,
        vararg args: Pair<String, String>,
    ) {
        sender.sendMessage(MiniMessage.miniMessage().deserialize(core.localization.line(key, sender, args.toMap())))
    }
}
