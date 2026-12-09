package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.i18n.Localization
import dev.roxandi.manimals.core.simulation.LodStatus
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.config.MiniMessageStyle
import dev.roxandi.manimals.engine.config.Severity
import dev.roxandi.manimals.engine.config.TimeUnit
import dev.roxandi.manimals.engine.config.format
import org.bukkit.Location
import org.bukkit.Server
import org.bukkit.command.CommandSender
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import java.util.Locale
import java.util.UUID

// The lines of `/ma debug lod`: the animals by level, then what the last server tick served and spent.
private fun lodLines(
    status: LodStatus,
    sender: CommandSender,
    lang: Localization,
): List<String> {
    val counts = Lod.entries.joinToString(", ") { "${it.name.lowercase()} ${status.counts[it] ?: 0}" }
    val spent = String.format(Locale.ROOT, "%.2f", status.millis)
    val budget = String.format(Locale.ROOT, "%.1f", status.budget.maxMillis)
    return listOf(
        lang.line("command.debug.lod.counts", sender, mapOf("counts" to counts)),
        lang.line(
            "command.debug.lod.tick",
            sender,
            mapOf(
                "served" to status.served.toString(),
                "millis" to spent,
                "budget" to budget,
                "max" to status.budget.maxAnimals.toString(),
            ),
        ),
    )
}

// How far `/ma inspect` and `/ma behavior` look for the animal a player points at.
private const val TARGET_REACH = 10.0

// A conservative limit for `/ma time`; a larger jump is a typo, not a debug run.
private const val MOST_TIME_SCALE = 100.0

private val DURATION = Regex("""(\d{1,19}(?:\.\d{1,19})?)(t|s|m|h|d|gd)""")

// The built-in English, for the tests and the moment before the content is loaded.
private val BUILTIN: Localization by lazy { Localization.builtin() }

/**
 * `/ma reload`, `validate`, `spawn`, `inspect`, `debug`, `behavior` and `time`. It parses the arguments and formats
 * the answer in the language of the sender; [MaActions] does the work. Each subcommand needs `manimals.admin.<name>`;
 * the wildcard `manimals.admin.*` grants all of them.
 */
@Suppress(
    "TooManyFunctions",
    "ReturnCount",
    "CyclomaticComplexMethod",
    "ComplexCondition",
    "MaxLineLength",
    "LongMethod",
)
internal class MaCommand(
    private val actions: MaActions,
    private val server: Server,
    private val lang: () -> Localization = { BUILTIN },
) {
    /** The lines of one command; MiniMessage markup is already escaped by the report. */
    @Suppress("CyclomaticComplexMethod", "ReturnCount")
    fun handle(
        sender: CommandSender,
        args: List<String>,
    ): List<String> {
        val sub = args.firstOrNull()?.lowercase()
        if (sub == null || sub == "help") {
            if (!sender.hasPermission(ROOT)) return denied(ROOT, sender)
            return usage(sender)
        }
        if (!sender.hasPermission(ROOT) && !sender.hasPermission("$ROOT.$sub")) {
            return denied("$ROOT.$sub or $ROOT", sender)
        }
        val rest = args.drop(1)
        return when (sub) {
            "reload" -> {
                report(
                    actions.reload(),
                    "command.reload.done",
                    "command.reload.failed",
                    sender,
                    mapOf("revision" to actions.revision().toString()),
                )
            }

            "validate" -> {
                validate(rest, sender)
            }

            "spawn" -> {
                spawn(sender, rest)
            }

            "inspect" -> {
                inspect(sender, rest)
            }

            "debug" -> {
                debug(sender, rest)
            }

            "behavior" -> {
                behavior(sender, rest)
            }

            "time" -> {
                time(rest, sender)
            }

            else -> {
                usage(sender)
            }
        }
    }

    /** Suggestions for the greedy `/ma` argument Cloud registers. */
    fun suggest(
        sender: CommandSender,
        args: List<String>,
    ): List<String> {
        if (!sender.hasPermission(ROOT)) return emptyList()
        return when (args.size) {
            0, 1 -> {
                (SUBCOMMANDS + "help").filter { it.startsWith(args.firstOrNull().orEmpty()) }
            }

            2 -> {
                when (args[0]) {
                    "validate" -> speciesIds(args[1])
                    "spawn" -> speciesIds(args[1])
                    "behavior" -> listOf("graph", "trace", "set", "emit").filter { it.startsWith(args[1]) }
                    "debug" -> listOf("lod", "tag").filter { it.startsWith(args[1]) }
                    "time" -> listOf("0", "1", "2", "10").filter { it.startsWith(args[1]) }
                    else -> emptyList()
                }
            }

            else -> {
                emptyList()
            }
        }
    }

    private fun validate(
        rest: List<String>,
        sender: CommandSender,
    ): List<String> {
        val report = actions.validate()
        val lines = report(report, "command.validate.ok", "command.validate.failed", sender)
        val asked = rest.firstOrNull() ?: return lines
        val id = speciesId(asked) ?: return lines + line("command.validate.notSpecies", sender, "id" to asked)
        val compiled = actions.species().any { it.id == id }
        val key = if (compiled) "command.validate.compiled" else "command.validate.notCompiled"
        return lines + line(key, sender, "id" to id.toString())
    }

    @Suppress("ReturnCount")
    private fun spawn(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> {
        val (plain, at) = splitAt(raw)
        if ("--at" in raw && at == null) {
            return listOf(line("command.spawn.at", sender))
        }
        val id =
            plain.firstOrNull()?.let { speciesId(it) }
                ?: return listOf(line("command.spawn.usage", sender))
        val species =
            actions.species().firstOrNull { it.id == id }
                ?: return listOf(line("command.spawn.unknown", sender, "species" to id.toString()))
        var breed: String? = null
        val genes = LinkedHashMap<String, Double>()
        plain.drop(1).forEach { token ->
            if ('=' in token) {
                val name = token.substringBefore('=')
                val gene =
                    species.genes[name]
                        ?: return listOf(
                            line(
                                "command.spawn.noGene",
                                sender,
                                "species" to id.toString(),
                                "gene" to name,
                            ),
                        )
                if (gene !is GeneSpec.Range) {
                    return listOf(line("command.spawn.alleles", sender, "gene" to name))
                }
                val value =
                    value(token.substringAfter('='), gene)
                        ?: return listOf(
                            line(
                                if (gene.isDuration) "command.spawn.numberOrDuration" else "command.spawn.number",
                                sender,
                                "gene" to name,
                            ),
                        )
                if (value !in gene.min..gene.max) {
                    return listOf(
                        line(
                            "command.spawn.range",
                            sender,
                            "gene" to name,
                            "min" to gene.min.toString(),
                            "max" to gene.max.toString(),
                            "value" to value.toString(),
                        ),
                    )
                }
                genes[name] = value
            } else if (breed == null) {
                breed = token
            } else {
                return listOf(line("command.spawn.unexpected", sender, "token" to token))
            }
        }
        val location =
            at ?: (sender as? Player)?.location
                ?: return listOf(line("command.spawn.console", sender))
        return actions.spawn(id, breed, genes, location, sender)
    }

    private fun inspect(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> {
        val sourceIndex = raw.indexOf("--source")
        if (sourceIndex >= 0 && sourceIndex == raw.lastIndex) {
            return listOf(line("command.inspect.usage", sender))
        }
        val source = raw.getOrNull(sourceIndex + 1).takeIf { sourceIndex >= 0 }
        val plain = without(raw, "--source")
        if (plain.size > 1) return listOf(line("command.inspect.usage", sender))
        val entity = entity(sender, plain.firstOrNull())
        return entity?.let { actions.inspect(it, source, sender) } ?: noTarget(sender)
    }

    private fun debug(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> =
        when (raw.firstOrNull()) {
            "lod" -> {
                lodLines(actions.lod(), sender, lang())
            }

            "tag" -> {
                val entity = entity(sender, raw.drop(1).firstOrNull()) ?: return noTarget(sender)
                val key = if (actions.debugTag(entity)) "command.debug.tagOn" else "command.debug.tagOff"
                listOf(line(key, sender, "id" to entity.uniqueId.toString()))
            }

            else -> {
                listOf(line("command.debug.usage", sender))
            }
        }

    @Suppress("ReturnCount")
    private fun behavior(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> {
        val what = raw.firstOrNull() ?: return listOf(line("command.behavior.usage", sender))
        when (what) {
            "graph" -> {
                val plain = raw.drop(1).filterNot { it.startsWith("--") }
                val id =
                    plain.firstOrNull()?.let(::speciesId)
                        ?: entity(sender, null)?.let { e -> actions.speciesOf(e)?.id }
                        ?: return listOf(line("command.behavior.noAnimal", sender))
                val graph =
                    actions.behaviorGraph(id)
                        ?: return listOf(line("command.behavior.noGraph", sender, "species" to id.toString()))
                return listOf(line("command.behavior.graph", sender, "species" to id.toString())) +
                    graph.trimEnd().lines()
            }

            "trace" -> {
                val on =
                    when (raw.getOrNull(1)?.lowercase()) {
                        "on" -> true
                        "off" -> false
                        else -> return listOf(line("command.behavior.traceUsage", sender))
                    }
                val entity = entity(sender, raw.getOrNull(2)) ?: return noTarget(sender)
                if (raw.size > TRACE_PARTS) return listOf(line("command.behavior.traceUsage", sender))
                return if (actions.behaviorTrace(entity, on)) {
                    listOf(
                        line(
                            "command.behavior.trace",
                            sender,
                            "state" to line(if (on) "command.on" else "command.off", sender),
                            "id" to entity.uniqueId.toString(),
                        ),
                    )
                } else {
                    noBehavior(sender)
                }
            }

            "set" -> {
                val region =
                    raw.getOrNull(1) ?: return listOf(line("command.behavior.setUsage", sender))
                val state =
                    raw.getOrNull(2) ?: return listOf(line("command.behavior.setUsage", sender))
                val entity = entity(sender, raw.getOrNull(3)) ?: return noTarget(sender)
                if (raw.size > SET_PARTS) return listOf(line("command.behavior.setUsage", sender))
                return if (actions.behaviorSet(entity, region, state)) {
                    listOf(line("command.behavior.set", sender, "region" to region, "state" to state))
                } else {
                    listOf(line("command.behavior.noState", sender, "region" to region, "state" to state))
                }
            }

            "emit" -> {
                val event =
                    raw.getOrNull(1) ?: return listOf(line("command.behavior.emitUsage", sender))
                val arguments = raw.drop(2).filter { '=' in it }
                val target = raw.drop(2).lastOrNull()?.takeIf { '=' !in it }
                val entity = entity(sender, target) ?: return noTarget(sender)
                val sent =
                    actions.behaviorEmit(
                        entity,
                        BehaviorEvent(
                            event,
                            arguments.associate {
                                it.substringBefore('=') to
                                    valueOf(it.substringAfter('='))
                            },
                        ),
                    )
                return if (sent) {
                    listOf(
                        line("command.behavior.emitted", sender, "event" to event, "id" to entity.uniqueId.toString()),
                    )
                } else {
                    noBehavior(sender)
                }
            }

            else -> {
                return listOf(line("command.behavior.usage", sender))
            }
        }
    }

    private fun time(
        raw: List<String>,
        sender: CommandSender,
    ): List<String> {
        val text = raw.firstOrNull()
        if (text == null) return actions.timeScale(null, sender)
        val value =
            text.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..MOST_TIME_SCALE }
                ?: return listOf(
                    line("command.time.range", sender, "max" to MOST_TIME_SCALE.toString()),
                )
        return actions.timeScale(value, sender)
    }

    private fun report(
        result: LoadReport,
        success: String,
        failure: String,
        sender: CommandSender,
        values: Map<String, String> = emptyMap(),
    ): List<String> = reportLines(result, lang().line(success, sender, values), lang().line(failure, sender, values))

    private fun usage(sender: CommandSender): List<String> = lang().lines("command.usage", sender)

    private fun line(
        key: String,
        sender: CommandSender,
        vararg values: Pair<String, String>,
    ): String = lang().line(key, sender, values.toMap())

    private fun noTarget(sender: CommandSender): List<String> = listOf(line("command.noTarget", sender))

    private fun noBehavior(sender: CommandSender): List<String> = listOf(line("command.noBehavior", sender))

    private fun speciesIds(prefix: String): List<String> =
        actions
            .species()
            .map { it.id }
            .filter { it.value.startsWith(prefix) || it.path.startsWith(prefix) }
            .map { it.value }

    private fun entity(
        sender: CommandSender,
        text: String?,
    ): Entity? {
        if (text != null) {
            val id = runCatching { UUID.fromString(text) }.getOrNull() ?: return null
            return server.getEntity(id)
        }
        return (sender as? Player)?.getTargetEntity(TARGET_REACH.toInt())
    }

    private fun without(
        raw: List<String>,
        flag: String,
    ): List<String> {
        val index = raw.indexOf(flag)
        if (index < 0) return raw
        return raw.filterIndexed { i, _ -> i != index && i != index + 1 }
    }

    private fun splitAt(raw: List<String>): Pair<List<String>, Location?> {
        val index = raw.indexOf("--at")
        if (index < 0) return raw to null
        val values =
            raw
                .getOrNull(index + 1)
                ?.split(',')
                ?.map(String::trim)
                .orEmpty()
        if (values.size != AT_PARTS) return (raw.filterIndexed { i, _ -> i != index && i != index + 1 }) to null
        val world = server.getWorld(values[0])
        val x = values[1].toDoubleOrNull()
        val y = values[2].toDoubleOrNull()
        val z = values[3].toDoubleOrNull()
        val location =
            if (world != null && x != null && y != null && z != null &&
                x.isFinite() && y.isFinite() && z.isFinite()
            ) {
                Location(world, x, y, z)
            } else {
                null
            }
        val inside =
            world != null && location != null &&
                location.y >= world.minHeight.toDouble() && location.y < world.maxHeight.toDouble() &&
                world.worldBorder.isInside(location)
        return raw.filterIndexed { i, _ -> i != index && i != index + 1 } to location.takeIf { inside }
    }

    private fun speciesId(text: String): NamespacedId? =
        NamespacedId.parse(if (':' in text) text else "${NamespacedId.DEFAULT_NAMESPACE}:$text")

    private fun value(
        text: String,
        gene: GeneSpec.Range,
    ): Double? {
        if (!gene.isDuration) return text.toDoubleOrNull()?.takeIf { it.isFinite() }
        val match = DURATION.matchEntire(text) ?: return null
        val amount = match.groupValues[1].toDoubleOrNull() ?: return null
        val unit = TimeUnit.entries.firstOrNull { it.symbol == match.groupValues[2] } ?: return null
        return amount * unit.ticks
    }

    private fun valueOf(text: String): Any =
        text.toDoubleOrNull() ?: when (text.lowercase()) {
            "true" -> true
            "false" -> false
            else -> text
        }

    private fun denied(
        permission: String,
        sender: CommandSender,
    ): List<String> = listOf(line("command.denied", sender, "permission" to permission))

    private companion object {
        private const val ROOT = "manimals.admin"
        private const val AT_PARTS = 4
        private const val TRACE_PARTS = 3
        private const val SET_PARTS = 4
        private val SUBCOMMANDS = listOf("reload", "validate", "spawn", "inspect", "debug", "behavior", "time")
    }
}

/**
 * The lines of a load report; `/ma reload` and `/ma validate` show the same. [success] and [failure] are already in
 * the language of the sender; the note about the schemas is technical and stays in English.
 */
internal fun reportLines(
    result: LoadReport,
    success: String,
    failure: String,
): List<String> {
    val warnings = result.diagnostics.count { it.severity == Severity.WARNING }
    val headline =
        if (result.failed) {
            failure
        } else {
            "$success (${result.diagnostics.size - warnings} errors, $warnings warnings)"
        }
    val note =
        if (result.keysChecked) {
            emptyList()
        } else {
            listOf("MAnimals: no section schemas are registered yet; content keys are not checked")
        }
    return listOf("MAnimals: $headline") + note + format(result.diagnostics, MiniMessageStyle)
}
