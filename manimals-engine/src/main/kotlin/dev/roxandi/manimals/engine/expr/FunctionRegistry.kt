package dev.roxandi.manimals.engine.expr

/** Words that cannot be registered or be a bare value. */
internal val RESERVED =
    setOf(
        "new",
        "for",
        "while",
        "do",
        "if",
        "else",
        "function",
        "return",
        "let",
        "const",
        "break",
        "continue",
        "switch",
        "case",
        "import",
        "instanceof",
        "null",
        "try",
        "throw",
        "true",
        "false",
        "and",
        "or",
        "not",
        "eq",
        "ne",
        "lt",
        "le",
        "gt",
        "ge",
        "in",
    )

/** The type of a value in an expression. [ANY] is only known at evaluation time; [TAG] is `#name`. */
enum class ExprType { NUMBER, BOOL, TEXT, TAG, ANY }

sealed interface ArgType {
    data object Number : ArgType

    /** A quoted text. */
    data object Text : ArgType

    /** A name, bare or quoted. It is checked against the vocabulary of [kind], if there is one. */
    data class Name(
        val kind: String,
    ) : ArgType

    /** `#tag` or the id of a species. */
    data object Target : ArgType

    /** `#tag` or a `provider:id` item: the name reaches the host as written, so a tag keeps its `#`. */
    data object Itemed : ArgType
}

/** A word of expressions. Without arguments it is written bare: `night`. [plugin] owns it (R-CFG-11). */
data class FunctionSignature(
    val name: String,
    val args: List<ArgType>,
    val result: ExprType,
    val plugin: String? = null,
)

/**
 * The words that expressions may use (R-EXP-02), the only way for an expression to reach anything. The built-in
 * ones are here from the start; modules and bridges add theirs. A bridge registers even when its plugin is absent,
 * [hasPlugin] tells.
 */
class FunctionRegistry(
    private val hasPlugin: (String) -> Boolean,
) {
    private val functions = LinkedHashMap<String, FunctionSignature>()
    private val vocabularies = HashMap<String, Set<String>>()

    init {
        builtIns().forEach(::register)
    }

    fun register(signature: FunctionSignature) {
        require(signature.name !in functions) { "word ${signature.name} is registered twice" }
        require(signature.name !in RESERVED) { "${signature.name} is a keyword" }
        functions[signature.name] = signature
    }

    /** The names that an [ArgType.Name] of [kind] accepts, such as all needs. */
    fun vocabulary(
        kind: String,
        names: Collection<String>,
    ) {
        vocabularies[kind] = vocabularies[kind].orEmpty() + names
    }

    internal fun find(name: String): FunctionSignature? = functions[name]

    /** Every registered word, for the pre-check of the plugins it needs. */
    internal fun all(): List<FunctionSignature> = functions.values.toList()

    /** Registered expression signatures for the DSL reference. */
    fun signatures(): List<FunctionSignature> = all()

    internal val words: Set<String> get() = functions.keys

    internal fun vocabularyOf(kind: String): Set<String>? = vocabularies[kind]

    internal fun wordsOf(kind: String): Set<String>? = vocabularyOf(kind)

    internal fun missing(plugin: String?) = plugin != null && !hasPlugin(plugin)
}

private fun builtIns(): List<FunctionSignature> {
    fun words(
        type: ExprType,
        vararg names: String,
    ) = names.map { FunctionSignature(it, emptyList(), type) }

    fun function(
        name: String,
        result: ExprType,
        vararg args: ArgType,
    ) = FunctionSignature(name, args.toList(), result)

    val number = ArgType.Number
    val named = listOf("need", "emotion", "trait", "gene")
    return named.map { function(it, ExprType.NUMBER, ArgType.Name(it)) } +
        words(ExprType.NUMBER, "bravery", "aggression", "sociability", "curiosity", "docility") +
        words(ExprType.NUMBER, "trust", "age", "state_time", "time", "light") +
        words(ExprType.TEXT, "stage", "mood", "activity", "posture", "weather", "biome", "block_below") +
        words(ExprType.BOOL, "night", "sheltered", "in_water", "owner_online", "ridden") +
        listOf(
            // The types of var, trait and near.
            function("var", ExprType.ANY, ArgType.Name("var")),
            function("has_tag", ExprType.BOOL, ArgType.Name("tag")),
            function("near", ExprType.BOOL, ArgType.Target, number),
            function("holding", ExprType.BOOL, ArgType.Itemed),
            function("owner_near", ExprType.BOOL, number),
            function("tag", ExprType.TAG, ArgType.Name("tag")),
            function("random", ExprType.NUMBER),
            function("clamp", ExprType.NUMBER, number, number, number),
            function("lerp", ExprType.NUMBER, number, number, number),
            function("min", ExprType.NUMBER, number, number),
            function("max", ExprType.NUMBER, number, number),
            // R-EXP-02: the bridge of PlaceholderAPI answers it; without that plugin it is off (R-CFG-11).
            FunctionSignature("papi", listOf(ArgType.Text), ExprType.ANY, plugin = PLACEHOLDER_API),
            // R-BRG-04: the regions of WorldGuard; without the plugin both are off (R-CFG-11).
            FunctionSignature("region", listOf(ArgType.Name("region")), ExprType.BOOL, plugin = WORLD_GUARD),
            FunctionSignature("region_flag", listOf(ArgType.Name("flag")), ExprType.BOOL, plugin = WORLD_GUARD),
            // R-BRG-02: the season of a world and its temperature come from RealisticSeasons and are off without it.
            FunctionSignature("season", emptyList(), ExprType.TEXT, plugin = REALISTIC_SEASONS),
            FunctionSignature("temperature", emptyList(), ExprType.NUMBER, plugin = REALISTIC_SEASONS),
        )
}

/** The plugin whose placeholders `papi()` reads. */
const val PLACEHOLDER_API: String = "PlaceholderAPI"

/** The plugin whose regions `region()` and `region_flag()` read (R-BRG-04). */
const val WORLD_GUARD: String = "WorldGuard"

/** The plugin whose calendar `season`, `temperature` and `season_change` read (R-BRG-02). */
const val REALISTIC_SEASONS: String = "RealisticSeasons"
