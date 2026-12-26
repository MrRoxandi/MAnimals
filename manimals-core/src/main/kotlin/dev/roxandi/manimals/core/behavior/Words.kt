package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.BehaviorStateType
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registry
import dev.roxandi.manimals.engine.behavior.AnyWordArg
import dev.roxandi.manimals.engine.behavior.BehaviorRegistries
import dev.roxandi.manimals.engine.behavior.BehaviorWord
import dev.roxandi.manimals.engine.behavior.BehaviorWordRegistry
import dev.roxandi.manimals.engine.behavior.BehaviorWords
import dev.roxandi.manimals.engine.behavior.WordArgsBuilder
import dev.roxandi.manimals.engine.behavior.WordsOf
import dev.roxandi.manimals.engine.behavior.wordChoice
import dev.roxandi.manimals.engine.behavior.wordList
import dev.roxandi.manimals.engine.behavior.wordSchema
import dev.roxandi.manimals.engine.config.ValueType

private val TEXT = ValueType.TEXT
private val NUMBER = ValueType.NUMBER
private val DURATION = ValueType.DURATION
private val TAG = ValueType.TAG

/** The plugin that owns crop words (R-BRG-05), as it is named in `paper-plugin.yml`. */
internal const val CUSTOM_CROPS = "CustomCrops"

internal fun word(
    id: String,
    plugin: String? = null,
    args: WordArgsBuilder.() -> Unit = {},
) = BehaviorWord(id, wordSchema(args), plugin)

private fun registry(
    words: List<BehaviorWord>,
    hasPlugin: (String) -> Boolean = { false },
): BehaviorWords = BehaviorWordRegistry(hasPlugin).apply { words.forEach(::register) }

/** Remembers which of the words that do nothing yet were asked for. */
private class Noted(
    private val words: BehaviorWords,
    private val inert: List<BehaviorWord>,
    private val kind: String,
    private val used: MutableSet<String>,
) : BehaviorWords by words {
    override fun reserved(id: String): Boolean = inert.any { it.id == id }

    override fun find(id: String): BehaviorWord? {
        if (reserved(id)) used += "$kind$id"
        return words.find(id)
    }
}

/** The goals of `goal:`. */
internal val GOAL_NAMES =
    listOf("wander", "graze", "eat", "use_station", "flee", "follow", "hunt", "move_to", "look_at", "stop")

// `target` names the targeter that says where to; the arguments of that targeter are written beside it.
internal fun WordArgsBuilder.goalArgs(variable: Boolean = true) {
    optional("height", NUMBER)
    optional("bite", TEXT)
    optional("contact", NUMBER)
    optional("speed", NUMBER)
    optional("r", NUMBER)
    optional("distance", NUMBER)
    optional("blocks", wordList(TEXT))
    optional("to", TEXT)
    optional("target", TEXT)
    optional("type", TEXT)
    // `name` of `target: var`; the `goal` mechanic has a `name` of its own.
    if (variable) optional("name", TEXT)
    optional("species", TEXT)
    optional("tag", TEXT)
}

// Words of the reference whose module is not written yet. They load, do nothing and are named in a warning.
internal val FUTURE_MECHANICS: List<BehaviorWord> =
    listOf(
        word("trust") { optional("add", NUMBER) },
        word("give_item") {
            required("item", ValueType.ID)
            optional("amount", ValueType.INT)
        },
        word("drop") {
            optional("item", ValueType.ID)
            optional("amount", ValueType.INT)
        },
        word("loot") { optional("table", TEXT) },
        word("place_block") { optional("type", TEXT) },
        word("break_block"),
        word("damage") { optional("amount", NUMBER) },
        word("heal") { optional("amount", NUMBER) },
        word("effect") {
            optional("type", TEXT)
            optional("time", DURATION)
            optional("level", ValueType.INT)
        },
        word("chat_emote") { optional("text", TEXT) },
        word("notify_owner") { optional("text", TEXT) },
    )

private val INERT_MECHANICS = FUTURE_MECHANICS

// `goto`, `cooldown`, `var` and a `signal` to itself are run by the engine.
private val ENGINE_MECHANICS =
    listOf(
        word("goto") { required("state", TEXT) },
        word("cooldown") {
            required("state", TEXT)
            required("time", DURATION)
        },
        word("var") {
            required("name", TEXT)
            optional("set", TEXT)
            optional("add", NUMBER)
        },
    )

private val WORKING_TARGETERS =
    listOf(
        word("self"),
        word("owner"),
        word("threat"),
        word("leader"),
        word("prey") { optional("r", NUMBER) },
        word("attacker"),
        word("herd") { optional("r", NUMBER) },
        word("flock") { optional("r", NUMBER) },
        word("roost") { optional("name", TEXT) },
        word("nearest") {
            optional("species", TEXT)
            optional("tag", TAG)
            optional("r", NUMBER)
        },
        word("players") {
            optional("r", NUMBER)
            optional("owner_only", ValueType.BOOL)
        },
        word("block") {
            required("type", TEXT)
            optional("r", NUMBER)
        },
        word("var") { required("name", TEXT) },
        word("home"),
        word("station") {
            optional("type", TEXT)
            optional("r", NUMBER)
        },
        // R-BRG-05: the plantings of the crop plugin; `ripe` without an argument asks for a ripe one.
        word("crop", plugin = CUSTOM_CROPS) {
            optional("r", NUMBER)
            optional("ripe", ValueType.BOOL)
        },
    )

// These point at nothing until their module is written.
private val FUTURE_TARGETERS =
    listOf(
        word("rider"),
        word("target"),
        word("mate"),
        word("young"),
        word("parent"),
    )

internal val TARGETERS = WORKING_TARGETERS + FUTURE_TARGETERS

private val WORKING_EVENTS =
    listOf(
        word("spawn"),
        word("load"),
        word("damaged") { optional("by", TEXT) },
        word("low_health"),
        word("sense") {
            required("tag", AnyWordArg)
            required("r", NUMBER)
        },
        word("sound") { optional("type", wordChoice("thunder")) },
        word("player_near") { required("r", NUMBER) },
        word("player_group") { required("r", NUMBER) },
        word("petted"),
        word("brushed"),
        word("rp") {
            optional("action", TEXT)
            optional("zone", TEXT)
            optional("player", TEXT)
        },
        word("interact") {
            optional("item", ValueType.ID)
            optional("bone", TEXT)
        },
        word("day"),
        word("night"),
        word("weather_change"),
        word("thunder"),
        word("goal_done"),
        word("goal_failed"),
        word("no_path"),
        word("stage_change"),
        word("mount"),
        word("dismount"),
        word("command") { optional("name", TEXT) },
        word("owner_join"),
        word("owner_leave"),
        word("owner_unreachable"),
        word("herd_leader_changed"),
        word("danger") { optional("defend", ValueType.BOOL) },
        word("marker") { required("name", TEXT) },
        word("signal") {
            required("name", TEXT)
            optional("defend", ValueType.BOOL)
        },
        word("timeout"),
        word("need_low") { optional("need", TEXT) },
        word("need_critical") { optional("need", TEXT) },
        word("ability") { optional("trait", TEXT) },
        word("fed") {
            optional("item", ValueType.ID)
            optional("quality", ValueType.INT)
            optional("favorite", ValueType.BOOL)
        },
        word("drank") { optional("quality", ValueType.INT) },
        word("product") {
            optional("product", TEXT)
            optional("quality", ValueType.INT)
            optional("station", TEXT)
        },
        // R-BRG-02: raised by the core for every animal when the season of its world changes.
        BehaviorWord(
            "season_change",
            wordSchema {
                optional("from", TEXT)
                optional("to", TEXT)
            },
            plugin = "RealisticSeasons",
        ),
    )

// Nothing raises these until their module is written.
private val FUTURE_EVENTS =
    listOf(
        word("birth"),
        word("death"),
        word("fall"),
        word("in_lava"),
        word("block_changed") { optional("r", NUMBER) },
        word("owner_return"),
        word("emotion_above") {
            optional("type", TEXT)
            optional("value", NUMBER)
        },
        word("mate_found"),
    )

/** `class:` names a state of the registry of the API; without `:` it belongs to `manimals`. */
internal fun stateId(text: String): NamespacedId? =
    NamespacedId.parse(if (':' in text) text else "${NamespacedId.DEFAULT_NAMESPACE}:$text")

private class StateWords(
    private val states: Registry<BehaviorStateType>,
) : BehaviorWords {
    override fun find(id: String): BehaviorWord? =
        stateId(id)?.let(states::get)?.let { state ->
            word(id) { state.parameterChoices.forEach { (key, values) -> optional(key, WordsOf(values)) } }
        }

    override val ids: Set<String> get() = states.all().map { it.id.toString() }.toSet()

    override fun missing(plugin: String?): Boolean = false
}

/** Every word of Behavior DSL the plugin knows. [hasPlugin] switches off the words of an absent plugin (R-CFG-11). */
internal fun coreBehaviorRegistries(
    states: Registry<BehaviorStateType>,
    inert: MutableSet<String> = mutableSetOf(),
    hasPlugin: (String) -> Boolean = { false },
): BehaviorRegistries =
    BehaviorRegistries(
        mechanics =
            Noted(
                registry(
                    CORE_MECHANICS.map { BehaviorWord(it.id, it.args, it.plugin) } +
                        BRIDGE_MECHANICS.map { BehaviorWord(it.id, it.args, it.plugin) } +
                        ENGINE_MECHANICS +
                        FUTURE_MECHANICS,
                    hasPlugin,
                ),
                INERT_MECHANICS,
                "",
                inert,
            ),
        targeters = Noted(registry(TARGETERS, hasPlugin), FUTURE_TARGETERS, "@", inert),
        events = Noted(registry(WORKING_EVENTS + FUTURE_EVENTS, hasPlugin), FUTURE_EVENTS, "on: ", inert),
        states = StateWords(states),
        goals = registry(GOAL_NAMES.map { word(it) { goalArgs() } }, hasPlugin),
    )
