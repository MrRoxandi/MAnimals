package dev.roxandi.manimals.engine.behavior

import dev.roxandi.quill.core.value.ValueType

/** What an argument of a behavior word may hold. */
sealed interface WordArgType

data class WordOf(
    val type: ValueType<*>,
) : WordArgType

data class WordsOf(
    val options: Set<String>,
) : WordArgType

data class WordsListOf(
    val item: WordArgType,
) : WordArgType

/** Not checked here: whoever reads the value does. */
data object AnyWordArg : WordArgType

data class WordArg(
    val type: WordArgType,
    val required: Boolean = false,
)

/** The arguments of one mechanic, targeter, event or goal. */
data class WordArgs(
    val fields: Map<String, WordArg> = emptyMap(),
)

class WordArgsBuilder {
    private val fields = LinkedHashMap<String, WordArg>()

    fun required(
        name: String,
        type: WordArgType,
    ) = add(name, WordArg(type, required = true))

    fun required(
        name: String,
        type: ValueType<*>,
    ) = required(name, WordOf(type))

    fun optional(
        name: String,
        type: WordArgType,
    ) = add(name, WordArg(type))

    fun optional(
        name: String,
        type: ValueType<*>,
    ) = optional(name, WordOf(type))

    internal fun build() = WordArgs(fields.toMap())

    private fun add(
        name: String,
        field: WordArg,
    ) {
        require(fields.put(name, field) == null) { "argument $name is declared twice" }
    }
}

fun wordSchema(block: WordArgsBuilder.() -> Unit): WordArgs = WordArgsBuilder().apply(block).build()

fun wordList(item: WordArgType) = WordsListOf(item)

fun wordList(type: ValueType<*>) = WordsListOf(WordOf(type))

fun wordChoice(vararg options: String) = WordsOf(options.toSet())
