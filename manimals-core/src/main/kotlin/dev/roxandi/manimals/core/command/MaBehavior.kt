package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import org.bukkit.command.CommandSender

// One `graph`, `trace on|off`, `set` or `emit` argument and its value.
private const val TRACE_PARTS = 2
private const val SET_PARTS = 3

/** `/ma behavior graph|trace|set|emit`: what the state machine of an animal is, and how to nudge it. */
internal class MaBehavior(
    private val actions: MaActions,
    private val arguments: MaArguments,
    private val replies: MaReplies,
    private val targets: MaTargets,
) {
    fun run(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> {
        val rest = raw.drop(1)
        return when (raw.firstOrNull()) {
            "graph" -> graph(sender, rest)
            "trace" -> trace(sender, rest)
            "set" -> set(sender, rest)
            "emit" -> emit(sender, rest)
            else -> listOf(replies.line("command.behavior.usage", sender))
        }
    }

    private fun graph(
        sender: CommandSender,
        rest: List<String>,
    ): List<String> {
        val id =
            rest.filterNot { it.startsWith("--") }.firstOrNull()?.let(arguments::speciesId)
                ?: targets.entity(sender, null)?.let { entity -> actions.speciesOf(entity)?.id }
        val graph = id?.let(actions::behaviorGraph)
        val species = id?.toString().orEmpty()
        return when {
            id == null -> {
                listOf(replies.line("command.behavior.noAnimal", sender))
            }

            graph == null -> {
                listOf(replies.line("command.behavior.noGraph", sender, "species" to species))
            }

            else -> {
                listOf(replies.line("command.behavior.graph", sender, "species" to species)) + graph.trimEnd().lines()
            }
        }
    }

    private fun trace(
        sender: CommandSender,
        rest: List<String>,
    ): List<String> {
        val on =
            when (rest.firstOrNull()?.lowercase()) {
                "on" -> true
                "off" -> false
                else -> null
            }
        val entity = targets.entity(sender, rest.getOrNull(1))
        val usage = listOf(replies.line("command.behavior.traceUsage", sender))
        return when {
            on == null -> {
                usage
            }

            entity == null -> {
                replies.noTarget(sender)
            }

            rest.size > TRACE_PARTS -> {
                usage
            }

            !actions.behaviorTrace(entity, on) -> {
                replies.noBehavior(sender)
            }

            else -> {
                val state = replies.line(if (on) "command.on" else "command.off", sender)
                listOf(
                    replies.line(
                        "command.behavior.trace",
                        sender,
                        "state" to state,
                        "id" to entity.uniqueId.toString(),
                    ),
                )
            }
        }
    }

    private fun set(
        sender: CommandSender,
        rest: List<String>,
    ): List<String> {
        val region = rest.getOrNull(0)
        val state = rest.getOrNull(1)
        val entity = targets.entity(sender, rest.getOrNull(2))
        val usage = listOf(replies.line("command.behavior.setUsage", sender))
        return when {
            region == null || state == null -> {
                usage
            }

            entity == null -> {
                replies.noTarget(sender)
            }

            rest.size > SET_PARTS -> {
                usage
            }

            !actions.behaviorSet(entity, region, state) -> {
                listOf(replies.line("command.behavior.noState", sender, "region" to region, "state" to state))
            }

            else -> {
                listOf(replies.line("command.behavior.set", sender, "region" to region, "state" to state))
            }
        }
    }

    private fun emit(
        sender: CommandSender,
        rest: List<String>,
    ): List<String> {
        val event = rest.firstOrNull()
        val tail = rest.drop(1)
        val entity = targets.entity(sender, tail.lastOrNull()?.takeIf { '=' !in it })
        return when {
            event == null -> {
                listOf(replies.line("command.behavior.emitUsage", sender))
            }

            entity == null -> {
                replies.noTarget(sender)
            }

            else -> {
                val values =
                    tail.filter { '=' in it }.associate {
                        it.substringBefore('=') to arguments.eventValue(it.substringAfter('='))
                    }
                val lines =
                    listOf(
                        replies.line(
                            "command.behavior.emitted",
                            sender,
                            "event" to event,
                            "id" to entity.uniqueId.toString(),
                        ),
                    )
                if (actions.behaviorEmit(entity, BehaviorEvent(event, values))) lines else replies.noBehavior(sender)
            }
        }
    }
}
