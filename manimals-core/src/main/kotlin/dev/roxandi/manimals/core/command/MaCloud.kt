package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.i18n.Localization
import io.papermc.paper.plugin.bootstrap.BootstrapContext
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.command.CommandSender
import org.incendo.cloud.execution.ExecutionCoordinator
import org.incendo.cloud.paper.PaperCommandManager
import org.incendo.cloud.paper.util.sender.PaperSimpleSenderMapper
import org.incendo.cloud.paper.util.sender.Source
import org.incendo.cloud.parser.standard.StringParser
import org.incendo.cloud.suggestion.SuggestionProvider

/**
 * Registers `/ma` on Cloud at the Paper bootstrap stage, as ARCHITECTURE §3 asks. [commands] is filled by the plugin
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

    val suggestions =
        SuggestionProvider.blockingStrings<Source> { command, input ->
            greedySuggestions(input.remainingInput()) { args ->
                commands()?.suggest(command.sender().source(), args).orEmpty()
            }
        }

    manager.command(
        manager
            .commandBuilder("ma")
            .handler { command -> send(commands(), command.sender().source(), "") },
    )
    manager.command(
        manager
            .commandBuilder("ma")
            .required("command", StringParser.greedyStringParser<Source>(), suggestions)
            .handler { command ->
                val line: String = command.get("command")
                send(commands(), command.sender().source(), line)
            },
    )
    return manager::onEnable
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
