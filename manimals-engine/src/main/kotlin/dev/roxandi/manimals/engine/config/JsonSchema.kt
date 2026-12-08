package dev.roxandi.manimals.engine.config

private const val NUMBER_PATTERN = """\d+(\.\d+)?([eE][+-]?\d+)?"""
private const val DURATION_PATTERN = """(0|\d+(\.\d+)?(t|s|m|h|d|gd))"""

// `diet+`, `diet-`, `needs!` of R-CFG-07.
private const val OPERATOR_KEY = """^.+[+!-]$"""

// What a file may write in place of any value: `~`, `*1.5` and `${name}`.
private const val INHERITED = "inherited"

private val HEADER_KEYS = listOf("id", "abstract", "extends", "params", "config-version")

/**
 * The JSON Schema (draft-07) of a config file, for completion and checks in an editor. A file takes keys from
 * templates and changes them with merge operators, so the schema requires no key and must not refuse a file
 * that the engine accepts.
 */
object JsonSchema {
    // Lenient on purpose: a required key may come from a template.
    fun generate(root: SectionType): String {
        val header = HEADER_KEYS.associateWith { emptyMap<String, Any>() }
        val file = section(root)
        val document =
            mapOf("\$schema" to "http://json-schema.org/draft-07/schema#") +
                file +
                ("properties" to header + (file.getValue("properties") as Map<*, *>)) +
                (
                    "definitions" to
                        mapOf(
                            INHERITED to
                                anyOfShapes(
                                    listOf(
                                        mapOf("type" to "null"),
                                        text("""^\*\d+(\.\d+)?$|\$\{"""),
                                    ),
                                ),
                        )
                )
        return json(document, "") + "\n"
    }

    /** What a value of [type] written as text looks like; null when any text does. */
    internal fun pattern(type: ValueType): String? =
        when (type) {
            ValueType.TEXT, ValueType.BOOL, ValueType.INT, ValueType.NUMBER -> null
            ValueType.DURATION -> "^$DURATION_PATTERN$"
            ValueType.RATE -> "^$NUMBER_PATTERN/(t|s|m|h|d|gd|$DURATION_PATTERN)$"
            ValueType.DENSITY -> "^$NUMBER_PATTERN/${NUMBER_PATTERN}b$"
            ValueType.NUMBER_RANGE -> """^-?$NUMBER_PATTERN\.\.-?$NUMBER_PATTERN$"""
            ValueType.DURATION_RANGE -> """^$DURATION_PATTERN\.\.$DURATION_PATTERN$"""
            ValueType.DISTRIBUTION -> """^(normal\(.*,.*\)|weighted\{.*\})$"""
            ValueType.CHANCE -> "^$NUMBER_PATTERN%?$"
            ValueType.ID -> "^[a-z0-9_.-]+(:[a-z0-9_./-]+)+$"
            ValueType.TAG -> "^[a-z0-9_./:-]+$"
            ValueType.FORMULA -> """^=.*\S"""
        }

    private fun shape(type: SchemaType): Map<String, Any> =
        when (type) {
            AnyType -> {
                emptyMap()
            }

            is ValueType -> {
                value(type)
            }

            is ChoiceType -> {
                mapOf("enum" to type.options)
            }

            is ListType -> {
                mapOf("type" to "array", "items" to inheritable(type.item))
            }

            // The names are free, so their type is left to the engine.
            is MapType -> {
                mapOf(
                    "type" to "object",
                    "patternProperties" to mapOf(OPERATOR_KEY to emptyMap<String, Any>()),
                    "additionalProperties" to inheritable(type.value),
                )
            }

            is SectionType -> {
                section(type)
            }

            is AnyOfType -> {
                anyOfShapes(type.options.map(::shape))
            }
        }

    private fun section(type: SectionType): Map<String, Any> =
        mapOf(
            "type" to "object",
            "properties" to
                type.fields.mapValues { (_, field) ->
                    val note = field.plugin?.let { mapOf("description" to "Needs the plugin $it") }
                    inheritable(field.type) + note.orEmpty()
                },
            "patternProperties" to mapOf(OPERATOR_KEY to emptyMap<String, Any>()),
            "additionalProperties" to false,
        )

    private fun inheritable(type: SchemaType) =
        anyOfShapes(listOf(shape(type), mapOf("\$ref" to "#/definitions/$INHERITED")))

    private fun value(type: ValueType): Map<String, Any> =
        when (type) {
            ValueType.TEXT -> mapOf("type" to listOf("string", "number", "boolean"))

            ValueType.BOOL -> mapOf("type" to "boolean")

            ValueType.INT -> mapOf("type" to "integer")

            ValueType.NUMBER -> mapOf("type" to "number")

            // A bare 0 and a bare share are numbers in YAML.
            ValueType.DURATION -> anyOfShapes(listOf(text(pattern(type)), mapOf("enum" to listOf(0))))

            ValueType.CHANCE -> anyOfShapes(listOf(text(pattern(type)), mapOf("type" to "number")))

            else -> text(pattern(type))
        }

    private fun text(pattern: String?) = mapOf("type" to "string", "pattern" to pattern.orEmpty())

    private fun anyOfShapes(shapes: List<Map<String, Any>>) = mapOf("anyOf" to shapes)
}

// ponytail: no JSON library is on the list for engine, and writing maps, lists and plain values is this short.
private fun json(
    value: Any,
    indent: String,
): String {
    val inner = "$indent  "

    fun block(
        lines: List<String>,
        open: Char,
        close: Char,
    ) = if (lines.isEmpty()) "$open$close" else lines.joinToString(",\n", "$open\n", "\n$indent$close") { inner + it }

    return when (value) {
        is Map<*, *> -> {
            block(value.entries.map { "${quoted(it.key as String)}: ${json(checkNotNull(it.value), inner)}" }, '{', '}')
        }

        is List<*> -> {
            block(value.map { json(checkNotNull(it), inner) }, '[', ']')
        }

        is String -> {
            quoted(value)
        }

        else -> {
            value.toString()
        }
    }
}

private fun quoted(text: String): String =
    text.asIterable().joinToString("", "\"", "\"") {
        when {
            it == '"' || it == '\\' -> "\\$it"
            it < ' ' -> "\\u%04x".format(it.code)
            else -> it.toString()
        }
    }
