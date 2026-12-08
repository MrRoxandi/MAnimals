package dev.roxandi.manimals.testkit

// ponytail: just enough JSON for the synthetic .bbmodel files, as no JSON library is available to testkit.
// Of the escapes only \" and \\ are understood; use a real parser before reading hand-made models.

internal fun toJson(value: Any?): String =
    when (value) {
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { "${toJson(it.key)}:${toJson(it.value)}" }
        is List<*> -> value.joinToString(",", "[", "]", transform = ::toJson)
        is String -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        else -> value.toString()
    }

private val TOKEN = Regex(""""(?:\\.|[^"\\])*"|[{}\[\]]|[^\s{}\[\]:,"]+""")
private val ESCAPE = Regex("""\\(.)""")

/** Objects become maps, arrays lists and strings strings; numbers, booleans and null stay as written. */
internal fun parseJson(text: String): Any? = value(TOKEN.findAll(text).map { it.value }.iterator())

private fun value(
    tokens: Iterator<String>,
    token: String = tokens.next(),
): Any? =
    when {
        token == "{" -> items(tokens, "}").chunked(2).associate { (key, item) -> key to item }
        token == "[" -> items(tokens, "]")
        token.startsWith('"') -> token.substring(1, token.length - 1).replace(ESCAPE, "$1")
        else -> token
    }

private fun items(
    tokens: Iterator<String>,
    end: String,
): List<Any?> =
    generateSequence { tokens.next().takeIf { it != end } }
        .map { value(tokens, it) }
        .toList()
