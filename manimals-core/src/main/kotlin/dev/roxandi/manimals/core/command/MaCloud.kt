package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.i18n.Localization
import io.papermc.paper.plugin.bootstrap.BootstrapContext
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.command.CommandSender
import org.incendo.cloud.CommandManager
import org.incendo.cloud.execution.ExecutionCoordinator
import org.incendo.cloud.paper.PaperCommandManager
import org.incendo.cloud.paper.util.sender.PaperSimpleSenderMapper
import org.incendo.cloud.paper.util.sender.Source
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

internal fun <C : Any> registerRoutes(
    manager: CommandManager<C>,
    commands: () -> MaCommands?,
    sender: (C) -> CommandSender,
) {
    manager.command(
        manager
            .commandBuilder("ma")
            .handler { command -> send(commands(), sender(command.sender()), "") },
    )
    manager.command(
        manager.commandBuilder("ma").literal("help").handler { send(commands(), sender(it.sender()), "help") },
    )
    for (sub in MaCommand.SUBCOMMANDS) {
        val suggestions =
            SuggestionProvider.blockingStrings<C> { command, input ->
                greedySuggestions(input.remainingInput()) { args ->
                    commands()?.suggest(sender(command.sender()), listOf(sub) + args.ifEmpty { listOf("") }).orEmpty()
                }
            }
        manager.command(
            manager
                .commandBuilder("ma")
                .literal(sub)
                .permission(Permission.anyOf(Permission.of(MaCommand.ROOT), Permission.of("${MaCommand.ROOT}.$sub")))
                .optional("arguments", StringParser.greedyStringParser<C>(), suggestions)
                .handler { command ->
                    val tail = command.optional<String>("arguments").orElse("")
                    send(commands(), sender(command.sender()), if (tail.isEmpty()) sub else "$sub $tail")
                },
        )
    }
}

internal fun send(
    commands: MaCommands?,
    sender: CommandSender,
    line: String,
) {
    if (commands == null) {
        sender.sendMessage(Component.text(NOT_READY.line("command.notReady", sender)))
        return
    }
    commands.handle(sender, line).forEach {
        sender.sendMessage(MiniMessage.miniMessage().deserialize(it))
    }
}

// The plugin is not ready only between the bootstrap and the load; the built-in English is enough there.
private val NOT_READY: Localization by lazy { Localization.builtin() }
