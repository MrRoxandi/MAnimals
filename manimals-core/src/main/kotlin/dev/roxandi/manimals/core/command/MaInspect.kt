package dev.roxandi.manimals.core.command

import org.bukkit.command.CommandSender

// The flag that names the field `/ma inspect` shows.
private const val SOURCE = "--source"

/** `/ma inspect [uuid] [--source path]`, `/ma debug lod` and `/ma debug tag [uuid]`. */
internal class MaInspect(
    private val actions: MaActions,
    private val arguments: MaArguments,
    private val replies: MaReplies,
    private val targets: MaTargets,
) {
    fun inspect(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> {
        val sourceIndex = raw.indexOf(SOURCE)
        val source = raw.getOrNull(sourceIndex + 1).takeIf { sourceIndex >= 0 }
        val plain = arguments.without(raw, SOURCE)
        val entity = targets.entity(sender, plain.firstOrNull())
        return when {
            sourceIndex >= 0 && sourceIndex == raw.lastIndex -> listOf(replies.line("command.inspect.usage", sender))
            plain.size > 1 -> listOf(replies.line("command.inspect.usage", sender))
            entity == null -> replies.noTarget(sender)
            else -> actions.inspect(entity, source, sender)
        }
    }

    fun debug(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> =
        when (raw.firstOrNull()) {
            "lod" -> {
                replies.lod(actions.lod(), sender)
            }

            "tag" -> {
                tag(sender, raw.drop(1).firstOrNull())
            }

            else -> {
                listOf(replies.line("command.debug.usage", sender))
            }
        }

    private fun tag(
        sender: CommandSender,
        text: String?,
    ): List<String> {
        val entity = targets.entity(sender, text) ?: return replies.noTarget(sender)
        val key = if (actions.debugTag(entity)) "command.debug.tagOn" else "command.debug.tagOff"
        return listOf(replies.line(key, sender, "id" to entity.uniqueId.toString()))
    }
}
