package dev.roxandi.manimals.engine.config

/** What a config value may look like, for [SchemaValidator] and [JsonSchema]. Build sections with [schema]. */
sealed interface SchemaType

/** A single value, mostly of the table of R-CFG-09. [expected] names it in messages. */
enum class ValueType(
    internal val expected: String,
) : SchemaType {
    TEXT("a text"),
    BOOL("true or false"),
    INT("a whole number"),
    NUMBER("a number"),
    DURATION("a duration such as 30s, 20t or 3gd"),
    RATE("a speed such as 4/h"),
    DENSITY("a density such as 6/4b"),
    NUMBER_RANGE("a range such as 0.85..1.15"),
    DURATION_RANGE("a range such as 20s..40s"),
    DISTRIBUTION("normal(mean, deviation) or weighted{a: 3, b: 1}"),
    CHANCE("a chance such as 0.05 or 5%"),

    /** An item or a loot table, `provider:id`. */
    ID("provider:id such as minecraft:saddle"),
    TAG("a tag name without #"),
    FORMULA("a formula starting with ="),
}

data class ChoiceType(
    val options: List<String>,
) : SchemaType

data class ListType(
    val item: SchemaType,
) : SchemaType

/** A map with names of the config author's choice, such as `needs`. */
data class MapType(
    val value: SchemaType,
    val key: SchemaType,
) : SchemaType

/** A map with known keys. */
data class SectionType(
    val fields: Map<String, Field>,
) : SchemaType

data class AnyOfType(
    val options: List<SchemaType>,
) : SchemaType

/** Not checked here: whoever reads the value does. */
data object AnyType : SchemaType

/** A key of a section. [plugin] owns the word: without that plugin it does nothing (R-CFG-11). */
data class Field(
    val type: SchemaType,
    val required: Boolean = false,
    val plugin: String? = null,
)

fun list(item: SchemaType) = ListType(item)

fun map(
    value: SchemaType,
    key: SchemaType = ValueType.TEXT,
) = MapType(value, key)

fun anyOf(vararg options: SchemaType) = AnyOfType(options.toList())

fun choice(vararg options: String) = ChoiceType(options.toList())

fun schema(block: SectionBuilder.() -> Unit): SectionType = SectionBuilder().apply(block).build()

class SectionBuilder {
    private val fields = LinkedHashMap<String, Field>()

    fun required(
        name: String,
        type: SchemaType,
        plugin: String? = null,
    ) = add(name, Field(type, required = true, plugin = plugin))

    fun optional(
        name: String,
        type: SchemaType,
        plugin: String? = null,
    ) = add(name, Field(type, plugin = plugin))

    internal fun build() = SectionType(fields.toMap())

    private fun add(
        name: String,
        field: Field,
    ) {
        require(fields.put(name, field) == null) { "key $name is declared twice" }
    }
}
