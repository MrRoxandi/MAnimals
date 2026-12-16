package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.content.PackInfo
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.command.CommandSender

internal val packActions = listOf("list", "info", "enable", "disable")
private const val PACK_ID_ARGUMENT = 3

internal fun MaActions.packSuggestions(args: List<String>): List<String> =
    if (args.size == PACK_ID_ARGUMENT && args[0] == "pack" && args[1] in packActions.drop(1)) {
        packs().keys.filter { it.startsWith(args.last()) }
    } else {
        emptyList()
    }

internal fun MaActions.pack(
    args: List<String>,
    sender: CommandSender,
    replies: MaReplies,
): List<String> {
    fun line(key: String) = replies.line("command.pack.$key", sender)

    fun summary(pack: PackInfo): String {
        val state =
            when {
                !pack.enabled -> line("disabled")
                pack.missing != null -> line("requires") + " " + MiniMessage.miniMessage().escapeTags(pack.missing)
                else -> line("active")
            }
        return "${pack.id} ${pack.version}: $state"
    }

    val action = args.firstOrNull()
    return when {
        args == listOf("list") -> {
            packs().values.map(::summary).ifEmpty { listOf(line("empty")) }
        }

        args.size != 2 || action !in packActions || action == "list" -> {
            listOf(line("usage"))
        }

        else -> {
            val pack = packs()[args[1]] ?: return listOf(line("unknown"))
            if (action == "info") {
                val authors = MiniMessage.miniMessage().escapeTags(pack.authors.joinToString())
                listOf(summary(pack), "${line("priority")}: ${pack.priority}", "${line("authors")}: $authors")
            } else {
                val report = togglePack(pack.id, action == "enable")
                replies.report(
                    report,
                    "command.reload.done",
                    "command.reload.failed",
                    sender,
                    mapOf("revision" to revision().toString()),
                )
            }
        }
    }
}
