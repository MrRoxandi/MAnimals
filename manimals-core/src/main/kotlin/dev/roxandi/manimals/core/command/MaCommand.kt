package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.content.LoadReport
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
private fun lodLines(status: LodStatus): List<String> {
    val counts = Lod.entries.joinToString(", ") { "${it.name.lowercase()} ${status.counts[it] ?: 0}" }
    val spent = String.format(Locale.ROOT, "%.2f", status.millis)
    val budget = String.format(Locale.ROOT, "%.1f", status.budget.maxMillis)
    return listOf(
        "MAnimals: LOD $counts",
        "MAnimals: last tick served ${status.served} animals in $spent ms of $budget ms; " +
            "up to ${status.budget.maxAnimals} animals a tick",
    )
}

// How far `/ma inspect` and `/ma behavior` look for the animal a player points at.
private const val TARGET_REACH = 10.0

// A conservative limit for `/ma time`; a larger jump is a typo, not a debug run.
private const val MOST_TIME_SCALE = 100.0

private val DURATION = Regex("""(\d{1,19}(?:\.\d{1,19})?)(t|s|m|h|d|gd)""")

/**
 * `/ma reload`, `validate`, `spawn`, `inspect`, `debug`, `behavior` and `time`. It parses the arguments and formats
 * the answer; [MaActions] does the work. Each subcommand needs `manimals.admin.<name>`; the wildcard
 * `manimals.admin.*` grants all of them.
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
) {
    /** The lines of one command; MiniMessage markup is already escaped by the report. */
    @Suppress("CyclomaticComplexMethod", "ReturnCount")
    fun handle(
        sender: CommandSender,
        args: List<String>,
    ): List<String> {
        val sub = args.firstOrNull()?.lowercase()
        if (sub == null || sub == "help") {
            if (!sender.hasPermission(ROOT)) return denied(ROOT)
            return usage()
        }
        if (!sender.hasPermission(ROOT) && !sender.hasPermission("$ROOT.$sub")) {
            return denied("$ROOT.$sub or $ROOT")
        }
        val rest = args.drop(1)
        return when (sub) {
            "reload" -> {
                report(
                    actions.reload(),
                    "content revision ${actions.revision()} published",
                    "content is not reloaded; revision ${actions.revision()} stays",
                )
            }

            "validate" -> {
                validate(rest)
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
                time(rest)
            }

            else -> {
                usage()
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

    private fun validate(rest: List<String>): List<String> {
        val report = actions.validate()
        val lines = report(report, "content is valid", "content is not valid")
        val asked = rest.firstOrNull() ?: return lines
        val id = speciesId(asked) ?: return lines + "MAnimals: not a species id: $asked"
        val compiled = actions.species().any { it.id == id }
        return lines + if (compiled) "MAnimals: species $id is compiled" else "MAnimals: species $id is not compiled"
    }

    @Suppress("ReturnCount")
    private fun spawn(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> {
        val (plain, at) = splitAt(raw)
        if ("--at" in raw && at == null) {
            return listOf("MAnimals: --at needs world,x,y,z inside the world")
        }
        val id =
            plain.firstOrNull()?.let { speciesId(it) }
                ?: return listOf("MAnimals: /ma spawn <species> [breed] [gene=value…] [--at world,x,y,z]")
        val species =
            actions.species().firstOrNull { it.id == id }
                ?: return listOf("MAnimals: there is no species $id")
        var breed: String? = null
        val genes = LinkedHashMap<String, Double>()
        plain.drop(1).forEach { token ->
            if ('=' in token) {
                val name = token.substringBefore('=')
                val gene =
                    species.genes[name]
                        ?: return listOf("MAnimals: the species $id has no gene $name")
                if (gene !is GeneSpec.Range) {
                    return listOf("MAnimals: gene $name is a pair of alleles; give it to breeding instead")
                }
                val value =
                    value(token.substringAfter('='), gene)
                        ?: return listOf(
                            "MAnimals: gene $name needs a number${if (gene.isDuration) " or a duration" else ""}",
                        )
                if (value !in gene.min..gene.max) {
                    return listOf("MAnimals: gene $name is from ${gene.min} to ${gene.max}, not $value")
                }
                genes[name] = value
            } else if (breed == null) {
                breed = token
            } else {
                return listOf("MAnimals: unexpected \"$token\"")
            }
        }
        val location =
            at ?: (sender as? Player)?.location
                ?: return listOf("MAnimals: from the console give --at world,x,y,z")
        return actions.spawn(id, breed, genes, location)
    }

    private fun inspect(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> {
        val sourceIndex = raw.indexOf("--source")
        if (sourceIndex >= 0 && sourceIndex == raw.lastIndex) {
            return listOf("MAnimals: /ma inspect [entity] [--source <path>]")
        }
        val source = raw.getOrNull(sourceIndex + 1).takeIf { sourceIndex >= 0 }
        val plain = without(raw, "--source")
        if (plain.size > 1) return listOf("MAnimals: /ma inspect [entity] [--source <path>]")
        val entity = entity(sender, plain.firstOrNull())
        return entity?.let { actions.inspect(it, source) } ?: noTarget()
    }

    private fun debug(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> =
        when (raw.firstOrNull()) {
            "lod" -> {
                lodLines(actions.lod())
            }

            "tag" -> {
                val entity = entity(sender, raw.drop(1).firstOrNull()) ?: return noTarget()
                if (actions.debugTag(entity)) {
                    listOf("MAnimals: debug tag on ${entity.uniqueId}")
                } else {
                    listOf("MAnimals: debug tag off ${entity.uniqueId}")
                }
            }

            else -> {
                listOf("MAnimals: /ma debug <lod|tag>")
            }
        }

    @Suppress("ReturnCount")
    private fun behavior(
        sender: CommandSender,
        raw: List<String>,
    ): List<String> {
        val what = raw.firstOrNull() ?: return listOf("MAnimals: /ma behavior <trace|graph|set|emit>")
        when (what) {
            "graph" -> {
                val plain = raw.drop(1).filterNot { it.startsWith("--") }
                val id =
                    plain.firstOrNull()?.let(::speciesId)
                        ?: entity(sender, null)?.let { e -> actions.speciesOf(e)?.id }
                        ?: return listOf("MAnimals: point at an animal or name a species")
                val graph = actions.behaviorGraph(id) ?: return listOf("MAnimals: species $id has no behavior")
                return listOf("MAnimals: behavior graph $id") + graph.trimEnd().lines()
            }

            "trace" -> {
                val on =
                    when (raw.getOrNull(1)?.lowercase()) {
                        "on" -> true
                        "off" -> false
                        else -> return listOf("MAnimals: /ma behavior trace <on|off> [entity]")
                    }
                val entity = entity(sender, raw.getOrNull(2)) ?: return noTarget()
                if (raw.size > TRACE_PARTS) return listOf("MAnimals: /ma behavior trace <on|off> [entity]")
                return if (actions.behaviorTrace(entity, on)) {
                    listOf("MAnimals: behavior trace ${if (on) "on" else "off"} ${entity.uniqueId}")
                } else {
                    noBehavior()
                }
            }

            "set" -> {
                val region = raw.getOrNull(1) ?: return listOf("MAnimals: /ma behavior set <region> <state> [entity]")
                val state = raw.getOrNull(2) ?: return listOf("MAnimals: /ma behavior set <region> <state> [entity]")
                val entity = entity(sender, raw.getOrNull(3)) ?: return noTarget()
                if (raw.size > SET_PARTS) return listOf("MAnimals: /ma behavior set <region> <state> [entity]")
                return if (actions.behaviorSet(entity, region, state)) {
                    listOf("MAnimals: $region goes to $state")
                } else {
                    listOf("MAnimals: the behavior has no state $region/$state")
                }
            }

            "emit" -> {
                val event =
                    raw.getOrNull(1) ?: return listOf("MAnimals: /ma behavior emit <event> [key=value…] [entity]")
                val arguments = raw.drop(2).filter { '=' in it }
                val target = raw.drop(2).lastOrNull()?.takeIf { '=' !in it }
                val entity = entity(sender, target) ?: return noTarget()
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
                    listOf("MAnimals: event $event sent to ${entity.uniqueId}")
                } else {
                    noBehavior()
                }
            }

            else -> {
                return listOf("MAnimals: /ma behavior <trace|graph|set|emit>")
            }
        }
    }

    private fun time(raw: List<String>): List<String> {
        val text = raw.firstOrNull()
        if (text == null) return actions.timeScale(null)
        val value =
            text.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..MOST_TIME_SCALE }
                ?: return listOf("MAnimals: a time scale is a number from 0 to $MOST_TIME_SCALE")
        return actions.timeScale(value)
    }

    private fun report(
        result: LoadReport,
        success: String,
        failure: String,
    ): List<String> = reportLines(result, success, failure)

    private fun usage(): List<String> =
        listOf(
            "MAnimals: /ma <reload|validate|spawn|inspect|debug|behavior|time>",
            "MAnimals: /ma spawn <species> [breed] [gene=value…] [--at world,x,y,z]",
            "MAnimals: /ma inspect [entity] [--source <path>]",
            "MAnimals: /ma debug <lod|tag>",
            "MAnimals: /ma behavior <trace|graph|set|emit>",
            "MAnimals: /ma time [multiplier]",
        )

    private fun noTarget(): List<String> = listOf("MAnimals: point at an animal or give its entity id")

    private fun noBehavior(): List<String> = listOf("MAnimals: this animal has no behavior")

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

    private companion object {
        private const val ROOT = "manimals.admin"
        private const val AT_PARTS = 4
        private const val TRACE_PARTS = 3
        private const val SET_PARTS = 4
        private val SUBCOMMANDS = listOf("reload", "validate", "spawn", "inspect", "debug", "behavior", "time")
    }
}

private fun denied(permission: String): List<String> = listOf("MAnimals: you need $permission")

/** The lines of a load report; `/ma reload` and `/ma validate` show the same. */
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
