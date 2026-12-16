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
    val animals = manager.commandBuilder("animals").permission(Permission.of("manimals.animals"))
    manager.command(
        animals.optional("args", StringParser.greedyStringParser<C>()).handler { command ->
            val who = sender(command.sender())
            val lines = commands()?.animals(who, split(optionalOf(command, "args").orEmpty()))
            lines.orEmpty().forEach { who.sendMessage(MiniMessage.miniMessage().deserialize(it)) }
        },
    )
    val root = manager.commandBuilder("ma")
    for (sub in TOOL_COMMANDS) {
        manager.command(
            root
                .literal(sub)
                .permission(permissionOf(sub))
                .optional("args", StringParser.greedyStringParser<C>(), suggestions(commands, sender, sub))
                .handler { command ->
                    val args = split(optionalOf(command, "args").orEmpty())
                    send(commands(), sender(command.sender()), listOf(sub) + args)
                },
        )
    }
    manager.command(root.handler { command -> send(commands(), sender(command.sender()), listOf("help")) })
    manager.command(
        root.literal("help").handler { command ->
            send(commands(), sender(command.sender()), listOf("help"))
        },
    )

    manager.command(
        root
            .literal("reload")
            .permission(permissionOf("reload"))
            .handler { command -> send(commands(), sender(command.sender()), listOf("reload")) },
    )

    manager.command(
        root
            .literal("validate")
            .permission(permissionOf("validate"))
            .optional("species", StringParser.stringParser<C>(), suggestions(commands, sender, "validate"))
            .handler { command ->
                send(commands(), sender(command.sender()), listOfNotNull("validate", optionalOf(command, "species")))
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
                    listOfNotNull(
                        "spawn",
                        optionalOf(command, "species"),
                        optionalOf(command, "breed"),
                    ) + split(optionalOf(command, "genes").orEmpty()),
                )
            },
    )

    val pack = root.literal("pack").permission(permissionOf("pack"))
    for (action in packActions) {
        val route = pack.literal(action)
        val path = listOf("pack", action)
        if (action == "list") {
            manager.command(route.handler { send(commands(), sender(it.sender()), path) })
        } else {
            manager.command(
                route
                    .required("id", StringParser.stringParser<C>(), suggestions(commands, sender, "pack", action))
                    .handler { send(commands(), sender(it.sender()), path + it.get<String>("id")) },
            )
        }
    }

    val inspect = root.literal("inspect").permission(permissionOf("inspect"))
    for (route in listOf(inspect, inspect.required("target", StringParser.stringParser<C>()))) {
        manager.command(
            route.handler { command ->
                send(commands(), sender(command.sender()), listOfNotNull("inspect", optionalOf(command, "target")))
            },
        )
        manager.command(
            route.literal("--source").required("path", StringParser.stringParser<C>()).handler { command ->
                val args =
                    listOfNotNull("inspect", optionalOf(command, "target"), "--source", command.get<String>("path"))
                send(commands(), sender(command.sender()), args)
            },
        )
    }

    manager.command(
        root
            .literal("debug")
            .literal("lod")
            .permission(permissionOf("debug"))
            .handler { command -> send(commands(), sender(command.sender()), listOf("debug", "lod")) },
    )

    manager.command(
        root
            .literal("debug")
            .literal("tag")
            .permission(permissionOf("debug"))
            .optional("target", StringParser.stringParser<C>())
            .handler { command ->
                send(commands(), sender(command.sender()), listOfNotNull("debug", "tag", optionalOf(command, "target")))
            },
    )

    manager.command(
        root
            .literal("behavior")
            .literal("graph")
            .permission(permissionOf("behavior"))
            .optional("species", StringParser.stringParser<C>(), suggestions(commands, sender, "behavior", "graph"))
            .handler { command ->
                send(
                    commands(),
                    sender(command.sender()),
                    listOfNotNull("behavior", "graph", optionalOf(command, "species")),
                )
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
                        listOfNotNull("behavior", "trace", state, optionalOf(command, "target")),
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
                    listOfNotNull(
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
                    listOf("behavior", "emit", command.get<String>("event")) +
                        split(optionalOf(command, "values").orEmpty()),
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
                    listOfNotNull("time", multiplier.orElse(null)?.toString()),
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
    vararg path: String,
): SuggestionProvider<C> =
    SuggestionProvider.blockingStrings<C> { command, input ->
        commands()?.suggest(sender(command.sender()), path.toList() + input.remainingInput()).orEmpty()
    }

private fun <C : Any> optionalOf(
    command: CommandContext<C>,
    name: String,
): String? = command.optional<String>(name).orElse(null)

internal fun send(
    commands: MaCommands?,
    sender: CommandSender,
    args: List<String>,
) {
    if (commands == null) {
        sender.sendMessage(Component.text(NOT_READY.line("command.notReady", sender)))
        return
    }
    commands.handle(sender, args).forEach {
        sender.sendMessage(MiniMessage.miniMessage().deserialize(it))
    }
}

// The plugin is not ready only between the bootstrap and the load; the built-in English is enough there.
private val NOT_READY: Localization by lazy { Localization.builtin() }
