package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.i18n.Localization
import io.papermc.paper.plugin.bootstrap.BootstrapContext
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.command.CommandSender
import org.incendo.cloud.CommandManager
import org.incendo.cloud.context.CommandContext
import org.incendo.cloud.execution.ExecutionCoordinator
import org.incendo.cloud.paper.PaperCommandManager
import org.incendo.cloud.paper.util.sender.PaperSimpleSenderMapper
import org.incendo.cloud.paper.util.sender.Source
import org.incendo.cloud.parser.standard.DoubleParser
import org.incendo.cloud.parser.standard.StringParser
import org.incendo.cloud.permission.Permission
import org.incendo.cloud.suggestion.SuggestionProvider

/**
 * Registers `/ma` on Cloud at the Paper bootstrap stage. [commands] is filled by the plugin
 * with [MAnimalsCore] once it is built; it is null only between the bootstrap and the plugin load. The returned
 * function enables the manager after the plugin is enabled.
 */
public fun registerMaOnCloud(
    context: BootstrapContext,
    commands: () -> MaCommands?,
): () -> Unit {
    val manager: PaperCommandManager.Bootstrapped<Source> =
        PaperCommandManager
            .builder(PaperSimpleSenderMapper.simpleSenderMapper())
            .executionCoordinator(ExecutionCoordinator.simpleCoordinator())
            .buildBootstrapped(context)
    registerRoutes(manager, commands) { it.source() }
    return manager::onEnable
}

@Suppress("LongMethod")
internal fun <C : Any> registerRoutes(
    manager: CommandManager<C>,
    commands: () -> MaCommands?,
    sender: (C) -> CommandSender,
) {
    val root = manager.commandBuilder("ma")
    manager.command(root.handler { command -> send(commands(), sender(command.sender()), "help") })
    manager.command(root.literal("help").handler { command -> send(commands(), sender(command.sender()), "help") })

    manager.command(
        root
            .literal("reload")
            .permission(permissionOf("reload"))
            .handler { command -> send(commands(), sender(command.sender()), "reload") },
    )

    manager.command(
        root
            .literal("validate")
            .permission(permissionOf("validate"))
            .optional("species", StringParser.stringParser<C>(), suggestions(commands, sender, "validate"))
            .handler { command ->
                send(commands(), sender(command.sender()), line("validate", optionalOf(command, "species")))
            },
    )

    manager.command(
        root
            .literal("spawn")
            .permission(permissionOf("spawn"))
            .optional("species", StringParser.stringParser<C>(), suggestions(commands, sender, "spawn"))
            .optional("breed", StringParser.stringParser<C>())
            .optional("genes", StringParser.greedyStringParser<C>())
            .handler { command ->
                send(
                    commands(),
                    sender(command.sender()),
                    line(
                        "spawn",
                        optionalOf(command, "species"),
                        optionalOf(command, "breed"),
                        optionalOf(command, "genes"),
                    ),
                )
            },
    )

    manager.command(
        root
            .literal("inspect")
            .permission(permissionOf("inspect"))
            .optional("target", StringParser.stringParser<C>(), suggestions(commands, sender, "inspect"))
            .handler { command ->
                send(commands(), sender(command.sender()), line("inspect", optionalOf(command, "target")))
            },
    )

    manager.command(
        root
            .literal("inspect")
            .literal("--source")
            .permission(permissionOf("inspect"))
            .required("path", StringParser.stringParser<C>())
            .handler { command ->
                send(commands(), sender(command.sender()), line("inspect", "--source", command.get<String>("path")))
            },
    )

    manager.command(
        root
            .literal("debug")
            .literal("lod")
            .permission(permissionOf("debug"))
            .handler { command -> send(commands(), sender(command.sender()), "debug lod") },
    )

    manager.command(
        root
            .literal("debug")
            .literal("tag")
            .permission(permissionOf("debug"))
            .optional("target", StringParser.stringParser<C>(), suggestions(commands, sender, "debug"))
            .handler { command ->
                send(commands(), sender(command.sender()), line("debug", "tag", optionalOf(command, "target")))
            },
    )

    manager.command(
        root
            .literal("behavior")
            .literal("graph")
            .permission(permissionOf("behavior"))
            .optional("species", StringParser.stringParser<C>(), suggestions(commands, sender, "behavior"))
            .handler { command ->
                send(commands(), sender(command.sender()), line("behavior", "graph", optionalOf(command, "species")))
            },
    )

    for (state in listOf("on", "off")) {
        manager.command(
            root
                .literal("behavior")
                .literal("trace")
                .literal(state)
                .permission(permissionOf("behavior"))
                .optional("target", StringParser.stringParser<C>())
                .handler { command ->
                    send(
                        commands(),
                        sender(command.sender()),
                        line("behavior", "trace", state, optionalOf(command, "target")),
                    )
                },
        )
    }

    manager.command(
        root
            .literal("behavior")
            .literal("set")
            .permission(permissionOf("behavior"))
            .required("region", StringParser.stringParser<C>())
            .required("state", StringParser.stringParser<C>())
            .optional("target", StringParser.stringParser<C>())
            .handler { command ->
                send(
                    commands(),
                    sender(command.sender()),
                    line(
                        "behavior",
                        "set",
                        command.get<String>("region"),
                        command.get<String>("state"),
                        optionalOf(command, "target"),
                    ),
                )
            },
    )

    manager.command(
        root
            .literal("behavior")
            .literal("emit")
            .permission(permissionOf("behavior"))
            .required("event", StringParser.stringParser<C>())
            .optional("values", StringParser.greedyStringParser<C>())
            .handler { command ->
                send(
                    commands(),
                    sender(command.sender()),
                    line("behavior", "emit", command.get<String>("event"), optionalOf(command, "values")),
                )
            },
    )

    manager.command(
        root
            .literal("time")
            .permission(permissionOf("time"))
            .optional("multiplier", DoubleParser.doubleParser<C>())
            .handler { command ->
                val multiplier = command.optional<Double>("multiplier")
                send(
                    commands(),
                    sender(command.sender()),
                    if (multiplier.isPresent) "time ${multiplier.get()}" else "time",
                )
            },
    )
}

private fun permissionOf(sub: String): Permission =
    Permission.anyOf(
        Permission.of(MaCommand.ROOT),
        Permission.of("${MaCommand.ROOT}.$sub"),
    )

private fun <C : Any> suggestions(
    commands: () -> MaCommands?,
    sender: (C) -> CommandSender,
    sub: String,
): SuggestionProvider<C> =
    SuggestionProvider.blockingStrings<C> { command, input ->
        val typed = split(input.remainingInput())
        val fragment = typed.lastOrNull().orEmpty()
        val line = listOf(sub) + typed.ifEmpty { listOf("") }
        commands()
            ?.suggest(sender(command.sender()), line)
            .orEmpty()
            .map { it.substringAfterLast(' ') }
            .filter { it.startsWith(fragment) }
    }

private fun <C : Any> optionalOf(
    command: CommandContext<C>,
    name: String,
): String? = command.optional<String>(name).orElse(null)

private fun line(
    sub: String,
    vararg parts: String?,
): String = (listOf(sub) + parts.filterNotNull().filter { it.isNotEmpty() }).joinToString(" ")

internal fun send(
    commands: MaCommands?,
    sender: CommandSender,
    line: String,
) {
    if (commands == null) {
        sender.sendMessage(Component.text(NOT_READY.line("command.notReady", sender)))
        return
    }
    commands.handle(sender, line, checkPermissions = false).forEach {
        sender.sendMessage(MiniMessage.miniMessage().deserialize(it))
    }
}

// The plugin is not ready only between the bootstrap and the load; the built-in English is enough there.
private val NOT_READY: Localization by lazy { Localization.builtin() }
