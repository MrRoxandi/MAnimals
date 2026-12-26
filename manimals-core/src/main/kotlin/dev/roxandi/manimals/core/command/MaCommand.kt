package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.i18n.Localization
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.Server
import org.bukkit.command.CommandSender

// A conservative limit for `/ma time`; a larger jump is a typo, not a debug run.
private const val MOST_TIME_SCALE = 100.0

// The built-in English, for the tests and the moment before the content is loaded.
private val BUILTIN: Localization by lazy { Localization.builtin() }

/**
 * `/ma reload`, `validate`, `spawn`, `inspect`, `debug`, `behavior` and `time`. It parses the arguments and formats
 * the answer in the language of the sender; [MaActions] does the work. Each subcommand needs `manimals.admin.<name>`;
 * the wildcard `manimals.admin.*` grants all of them.
 */
internal class MaCommand(
    private val actions: MaActions,
    server: Server,
    lang: () -> Localization = { BUILTIN },
) {
    private val arguments = MaArguments(server)
    private val replies = MaReplies(lang)
    private val targets = MaTargets(actions, server)
    private val spawn = MaSpawn(actions, arguments, replies)
    private val inspect = MaInspect(actions, arguments, replies, targets)
    private val behavior = MaBehavior(actions, arguments, replies, targets)

    /** The lines of one command. */
    fun handle(
        sender: CommandSender,
        args: List<String>,
        checkPermissions: Boolean = true,
    ): List<String> {
        val sub = args.firstOrNull()?.lowercase()
        return when {
            sub == null || sub == "help" -> {
                if (checkPermissions && !sender.hasPermission(ROOT)) {
                    replies.denied(ROOT, sender)
                } else {
                    replies.usage(sender)
                }
            }

            checkPermissions && !sender.hasPermission(ROOT) && !sender.hasPermission("$ROOT.$sub") -> {
                replies.denied("$ROOT.$sub or $ROOT", sender)
            }

            else -> {
                dispatch(sub, args.drop(1), sender)
            }
        }
    }

    /** Suggestions for the argument currently being typed. */
    fun suggest(
        sender: CommandSender,
        args: List<String>,
    ): List<String> {
        if (args.size < 2) {
            return (SUBCOMMANDS + "help").filter {
                it.startsWith(args.firstOrNull().orEmpty()) &&
                    (sender.hasPermission(ROOT) || (it != "help" && sender.hasPermission("$ROOT.$it")))
            }
        }
        return when {
            !sender.hasPermission(ROOT) && !sender.hasPermission("$ROOT.${args[0]}") -> emptyList()
            args.size == 2 -> suggestArgument(args[0], args[1])
            args.dropLast(1) == listOf("behavior", "graph") -> targets.speciesIds(args.last())
            else -> actions.diagnostics?.suggest(args) ?: actions.packSuggestions(args)
        }
    }

    private fun suggestArgument(
        sub: String,
        prefix: String,
    ): List<String> {
        if (sub in listOf("validate", "spawn", "preview")) {
            val flag = listOf("--profile").filter { sub == "validate" && it.startsWith(prefix) }
            return targets.speciesIds(prefix) + flag
        }
        val options =
            when (sub) {
                "profile" -> listOf("inspect")
                "population" -> listOf("list", "inspect", "preview")
                "docs", "schema" -> listOf("export")
                "lang" -> listOf("extract")
                "new" -> listOf("species")
                "cosmetic" -> listOf("tune")
                "pack" -> packActions
                "behavior" -> listOf("graph", "trace", "set", "emit")
                "debug" -> listOf("lod", "tag")
                "time" -> listOf("0", "1", "2", "10")
                else -> emptyList()
            }
        return options.filter { it.startsWith(prefix) }
    }

    private fun dispatch(
        sub: String,
        rest: List<String>,
        sender: CommandSender,
    ): List<String> =
        when (sub) {
            in TOOL_COMMANDS -> actions.tools?.run(sub, rest, sender) ?: replies.usage(sender)
            "reload" -> reload(sender)
            "validate" -> validate(rest, sender)
            "cosmetic" -> tune(rest, sender)
            "pack" -> actions.pack(rest, sender, replies)
            "spawn" -> spawn.run(sender, rest)
            "inspect" -> inspect.inspect(sender, rest)
            "debug" -> inspect.debug(sender, rest)
            "behavior" -> behavior.run(sender, rest)
            "time" -> time(rest, sender)
            else -> actions.diagnostics?.run(sub, rest, sender) ?: replies.usage(sender)
        }

    private fun tune(
        args: List<String>,
        sender: CommandSender,
    ): List<String> =
        try {
            val key = if (actions.tune(args)) "saved" else "usage"
            listOf(replies.line("command.cosmetic.$key", sender))
        } catch (_: java.io.IOException) {
            listOf(replies.line("command.cosmetic.failed", sender))
        }

    private fun reload(sender: CommandSender): List<String> =
        replies.report(
            actions.reload(),
            "command.reload.done",
            "command.reload.failed",
            sender,
            mapOf("revision" to actions.revision().toString()),
        )

    private fun validate(
        rest: List<String>,
        sender: CommandSender,
    ): List<String> {
        val profile = rest.firstOrNull() == "--profile"
        if (rest.size > (if (profile) 2 else 1)) return replies.usage(sender)
        val report = actions.validate()
        val details = actions.diagnostics?.validation(report, sender, profile, rest.getOrNull(1)).orEmpty()
        val lines =
            replies.report(report, "command.validate.ok", "command.validate.failed", sender) +
                (report.matrix + details).map(MiniMessage.miniMessage()::escapeTags)
        return if (profile || rest.isEmpty()) lines else lines + speciesResult(rest.first(), report, sender)
    }

    private fun speciesResult(
        asked: String,
        report: LoadReport,
        sender: CommandSender,
    ): List<String> {
        val id = arguments.speciesId(asked)
        return when {
            id == null -> {
                listOf(replies.line("command.validate.notSpecies", sender, "id" to asked))
            }

            id in report.candidates -> {
                listOf(replies.line("command.validate.compiled", sender, "id" to id.toString()))
            }

            else -> {
                listOf(replies.line("command.validate.notCompiled", sender, "id" to id.toString()))
            }
        }
    }

    private fun time(
        raw: List<String>,
        sender: CommandSender,
    ): List<String> {
        val text = raw.firstOrNull()
        val value = text?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..MOST_TIME_SCALE }
        return when {
            text == null -> actions.timeScale(null, sender)
            value == null -> listOf(replies.line("command.time.range", sender, "max" to MOST_TIME_SCALE.toString()))
            else -> actions.timeScale(value, sender)
        }
    }

    companion object {
        const val ROOT = "manimals.admin"
        val SUBCOMMANDS =
            listOf("reload", "validate", "spawn", "inspect", "debug", "behavior", "time", "cosmetic", "pack") +
                TOOL_COMMANDS + DIAGNOSTICS
    }
}
