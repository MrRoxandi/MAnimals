package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.AnyType
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.PatchApplier
import dev.roxandi.manimals.engine.config.RawNode
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.config.ValueType
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.manimals.engine.config.choice
import dev.roxandi.manimals.engine.config.list
import dev.roxandi.manimals.engine.config.schema
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.manimals.engine.expr.testRegistry
import dev.roxandi.manimals.testkit.Fixtures
import dev.roxandi.manimals.testkit.VirtualClock
import org.junit.jupiter.api.Assertions.assertEquals

internal fun behaviorYaml(
    text: String,
    file: String = "behaviors/test.yml",
): MapNode {
    val result = YamlLoader.load(file, text.trimIndent())
    assertEquals(emptyList<Diagnostic>(), result.diagnostics, file)
    return result.root as MapNode
}

internal fun behaviorFiles(fixtures: Map<String, String>): Map<String, MapNode> {
    val files = LinkedHashMap<String, MapNode>()
    fixtures.forEach { (path, text) ->
        if (path.startsWith("behaviors/") && path.endsWith(".yml")) {
            val id = path.removePrefix("behaviors/").removeSuffix(".yml")
            files[id] = behaviorYaml(text, path)
        }
    }
    return files
}

@Suppress("LongMethod")
internal fun behaviorRegistries(hasPlugin: (String) -> Boolean = { false }): BehaviorRegistries =
    BehaviorRegistries(
        mechanics =
            BehaviorWordRegistry(hasPlugin).apply {
                register(
                    BehaviorWord(
                        "need",
                        schema {
                            required("type", ValueType.TEXT)
                            optional("add", ValueType.NUMBER)
                        },
                    ),
                )
                register(
                    BehaviorWord(
                        "sound",
                        schema {
                            required("s", ValueType.TEXT)
                            optional("volume", ValueType.NUMBER)
                        },
                    ),
                )
                register(BehaviorWord("throw_rider", schema { optional("chance", ValueType.CHANCE) }))
                register(BehaviorWord("animation", schema { required("name", ValueType.TEXT) }))
                register(
                    BehaviorWord(
                        "emotion",
                        schema {
                            required("type", ValueType.TEXT)
                            optional("add", ValueType.NUMBER)
                        },
                    ),
                )
                register(BehaviorWord("signal", schema { required("name", ValueType.TEXT) }))
                register(BehaviorWord("goto", schema { required("state", ValueType.TEXT) }))
                register(
                    BehaviorWord(
                        "cooldown",
                        schema {
                            required("state", ValueType.TEXT)
                            required("time", ValueType.DURATION)
                        },
                    ),
                )
                register(
                    BehaviorWord(
                        "var",
                        schema {
                            required("name", ValueType.TEXT)
                            optional("set", ValueType.TEXT)
                            optional("add", ValueType.NUMBER)
                        },
                    ),
                )
                register(
                    BehaviorWord(
                        "give_item",
                        schema {
                            required("item", ValueType.ID)
                            optional("amount", ValueType.INT)
                        },
                    ),
                )
                register(BehaviorWord("goal", schema { required("blocks", list(ValueType.TEXT)) }))
                register(BehaviorWord("mode", schema { required("mode", choice("soft", "hard")) }))
                register(BehaviorWord("free", schema { optional("value", AnyType) }))
                register(BehaviorWord("nested", schema { optional("cfg", schema { required("a", ValueType.TEXT) }) }))
                register(
                    BehaviorWord(
                        "typed",
                        schema {
                            optional("rate", ValueType.RATE)
                            optional("density", ValueType.DENSITY)
                            optional("range", ValueType.NUMBER_RANGE)
                            optional("time", ValueType.DURATION_RANGE)
                            optional("dist", ValueType.DISTRIBUTION)
                            optional("chance", ValueType.CHANCE)
                            optional("item", ValueType.ID)
                            optional("tag", ValueType.TAG)
                            optional("formula", ValueType.FORMULA)
                            optional("flag", ValueType.BOOL)
                            optional("count", ValueType.INT)
                            optional("num", ValueType.NUMBER)
                            optional("list", list(ValueType.TEXT))
                        },
                    ),
                )
                register(
                    BehaviorWord("seasonal", schema { required("type", ValueType.TEXT) }, plugin = "RealisticSeasons"),
                )
            },
        targeters =
            BehaviorWordRegistry(hasPlugin).apply {
                register(BehaviorWord("self"))
                register(BehaviorWord("herd", schema { optional("r", ValueType.NUMBER) }))
                register(
                    BehaviorWord(
                        "station",
                        schema {
                            optional("type", ValueType.TEXT)
                            optional("r", ValueType.NUMBER)
                        },
                    ),
                )
            },
        events =
            BehaviorWordRegistry(hasPlugin).apply {
                register(BehaviorWord("damaged", schema { optional("by", ValueType.TEXT) }))
                register(BehaviorWord("petted"))
                register(BehaviorWord("goal_failed"))
                register(BehaviorWord("goal_done"))
                register(BehaviorWord("mount"))
                register(BehaviorWord("dismount"))
                register(BehaviorWord("thunder"))
                register(BehaviorWord("owner_return"))
                register(BehaviorWord("sound", schema { required("type", ValueType.TEXT) }))
                register(
                    BehaviorWord(
                        "sense",
                        schema {
                            optional("tag", ValueType.TEXT)
                            optional("r", ValueType.NUMBER)
                        },
                    ),
                )
                register(BehaviorWord("signal", schema { required("name", ValueType.TEXT) }))
                register(BehaviorWord("command", schema { required("name", ValueType.TEXT) }))
                register(BehaviorWord("timeout"))
                register(BehaviorWord("need_low", schema { optional("need", ValueType.TEXT) }))
                register(BehaviorWord("need_critical", schema { optional("need", ValueType.TEXT) }))
                register(
                    BehaviorWord(
                        "emotion_above",
                        schema {
                            optional("type", ValueType.TEXT)
                            optional("value", ValueType.NUMBER)
                        },
                    ),
                )
                register(BehaviorWord("season_change", plugin = "RealisticSeasons"))
            },
        states =
            BehaviorWordRegistry(hasPlugin).apply {
                register(BehaviorWord("manimals:breath_attack"))
                register(BehaviorWord("dragons:claw", plugin = "Dragons"))
            },
    )

internal class BehaviorTest(
    fixtures: Map<String, String> = Fixtures.all(),
    additions: Map<String, String> = emptyMap(),
    hasPlugin: (String) -> Boolean = { false },
    private val animations: Set<String>? = null,
) {
    val diagnostics = mutableListOf<Diagnostic>()
    val clock = VirtualClock()
    private val fixtures = fixtures
    val compiler =
        BehaviorCompiler(
            behaviorFiles(
                fixtures +
                    additions.mapKeys { (id, _) -> "behaviors/$id.yml" },
            ),
            behaviorRegistries(hasPlugin),
            ExpressionCompiler(testRegistry(), clock) {},
            PatchApplier(emptyList(), diagnostics, { _, _ -> null }),
        )

    fun compile(
        id: String,
        behavior: MapNode,
        params: Map<String, RawNode> = emptyMap(),
    ): CompiledBehavior? = compiler.compile(id, behavior, params, animations, diagnostics)

    fun compileText(
        id: String,
        text: String,
    ): CompiledBehavior? = compile(id, behaviorYaml(text, "behaviors/$id.yml"))

    fun compileFixture(id: String): CompiledBehavior? =
        compile(id, behaviorYaml(fixtures.getValue("behaviors/$id.yml"), "behaviors/$id.yml"))

    fun compileSpecies(species: String): CompiledBehavior? {
        val root = behaviorYaml(fixtures.getValue("species/$species.yml"), "species/$species.yml")
        val behavior = root["behavior"] as MapNode
        return compile(species, behavior)
    }

    fun codes(): List<String> = diagnostics.map { it.code.id }
}

/** Every field of the graph with the place it came from, for a golden file. */
internal fun dump(behavior: CompiledBehavior): String {
    val out = StringBuilder()
    out.append("behavior ").append(behavior.id).append('\n')
    behavior.vars.values.forEach { variable ->
        out
            .append("var ")
            .append(variable.name)
            .append(" type=")
            .append(variable.type.name.lowercase())
        variable.initial?.let { out.append(" initial=").append(arg(it)) }
        variable.decay?.let { out.append(" decay=").append(it.format()) }
        variable.ttl?.let { out.append(" ttl=").append(it.format()) }
        out.append("  # ").append(variable.source).append('\n')
    }
    behavior.triggers.forEach {
        out
            .append("trigger ")
            .append(call(it.event))
            .append(it.guard?.let { guard -> " if=\"" + guard.jexl + "\"" }.orEmpty())
            .append("  # ")
            .append(it.event.source)
            .append('\n')
        actions(it.actions, "  do ", out)
    }
    behavior.regions.forEach { region ->
        out
            .append("region ")
            .append(region.name)
            .append(" initial ")
            .append(region.initial.path)
            .append('\n')
        region.transitions.forEach { out.append("  transition ").append(transition(it)).append('\n') }
        region.interrupts.forEach { out.append("  interrupt ").append(transition(it)).append('\n') }
        region.states.forEach { dumpState(it, "  ", out) }
    }
    return out.toString()
}

@Suppress("LongMethod", "CyclomaticComplexMethod")
private fun dumpState(
    state: State,
    indent: String,
    out: StringBuilder,
) {
    out.append(indent).append("state ").append(state.path)
    state.history?.let { out.append(" history=").append(it.name.lowercase()) }
    if (state.final) out.append(" final")
    if (state.abstract) out.append(" abstract")
    out.append("  # ").append(state.source).append('\n')
    val field = "$indent  "
    state.animation?.let {
        out
            .append(field)
            .append("animation ")
            .append(it)
            .append('\n')
    }
    if (state.animationVariants.isNotEmpty()) {
        out
            .append(
                field,
            ).append("variants ")
            .append(state.animationVariants.joinToString(", "))
            .append('\n')
    }
    state.enterAnim?.let {
        out
            .append(field)
            .append("enter_anim ")
            .append(it)
            .append('\n')
    }
    state.exitAnim?.let {
        out
            .append(field)
            .append("exit_anim ")
            .append(it)
            .append('\n')
    }
    state.posture?.let {
        out
            .append(field)
            .append("posture ")
            .append(it)
            .append('\n')
    }
    state.minTime?.let {
        out
            .append(field)
            .append("min_time ")
            .append(it.format())
            .append('\n')
    }
    state.maxTime?.let {
        out
            .append(field)
            .append("max_time ")
            .append(it.format())
            .append('\n')
    }
    state.cooldown?.let {
        out
            .append(field)
            .append("cooldown ")
            .append(it.format())
            .append('\n')
    }
    if (state.tags.isNotEmpty()) {
        out
            .append(field)
            .append("tags ")
            .append(state.tags.joinToString(", "))
            .append('\n')
    }
    if (state.blocks.isNotEmpty()) {
        out
            .append(
                field,
            ).append("blocks ")
            .append(state.blocks.joinToString(", "))
            .append('\n')
    }
    state.classId?.let {
        out
            .append(field)
            .append("class ")
            .append(it)
            .append('\n')
    }
    state.goal?.let {
        out
            .append(field)
            .append("goal ")
            .append(call(it))
            .append('\n')
    }
    state.choose?.let { choose ->
        out
            .append(field)
            .append("choose inertia=")
            .append(choose.inertia)
            .append(" noise=")
            .append(choose.noise)
            .append(" threshold=")
            .append(choose.threshold)
            .append(" every=")
            .append(choose.every.format())
            .append('\n')
        choose.options.forEach { option ->
            out
                .append(
                    field,
                ).append("  option ")
                .append(option.target)
                .append(" score=\"")
                .append(option.score.jexl)
                .append('"')
            option.condition?.let { out.append(" when=\"").append(it.jexl).append('"') }
            out.append('\n')
        }
    }
    actions(state.onEnter, "$field on_enter ", out)
    actions(state.onExit, "$field on_exit ", out)
    state.onTick.forEach { tick ->
        out
            .append(field)
            .append("on_tick ")
            .append(tick.every.format())
            .append('\n')
        actions(tick.actions, "$field   ", out)
    }
    state.transitions.forEach {
        out
            .append(field)
            .append("transition ")
            .append(transition(it))
            .append('\n')
    }
    state.interrupts.forEach {
        out
            .append(field)
            .append("interrupt ")
            .append(transition(it))
            .append('\n')
    }
    state.children.forEach { dumpState(it, "$indent  ", out) }
}

private fun transition(transition: Transition): String =
    buildString {
        append(trigger(transition.trigger)).append(" -> ").append(transition.target)
        if (transition.history) append(" history")
        transition.guard?.let { append(" if=\"").append(it.jexl).append('"') }
        transition.chance?.let { append(" chance=").append(it) }
        if (transition.priority != 0) append(" priority=").append(transition.priority)
        transition.actions.forEach { append(" do=").append(action(it)) }
    } + "  # " + transition.source

private fun trigger(trigger: Trigger): String =
    when (trigger) {
        is Trigger.On -> "on " + call(trigger.event)
        is Trigger.When -> "when \"" + trigger.condition.jexl + "\""
        is Trigger.After -> "after " + range(trigger.ticks)
        Trigger.Done -> "done"
    }

private fun range(range: ValueRange<Ticks>): String =
    if (range.from == range.to) range.from.format() else range.from.format() + ".." + range.to.format()

private fun actions(
    actions: List<Action>,
    prefix: String,
    out: StringBuilder,
) {
    actions.forEach { out.append(prefix).append(action(it)).append('\n') }
}

private fun action(action: Action): String =
    buildString {
        append(call(action.mechanic))
        action.targeter?.let { append(" @").append(call(it)) }
        action.condition?.let { append(" ?\"").append(it.jexl).append('"') }
        action.delay?.let { append(" ~").append(it.format()) }
        append("  # ").append(action.source)
    }

private fun call(call: Call): String =
    if (call.args.isEmpty()) {
        call.name
    } else {
        call.name + call.args.entries.joinToString(", ", "(", ")") { (name, value) -> "$name=${arg(value)}" }
    }

private fun arg(value: Any?): String =
    when (value) {
        null -> "~"
        is Ticks -> value.format()
        is List<*> -> value.joinToString(", ", "[", "]") { arg(it) }
        else -> value.toString()
    }
