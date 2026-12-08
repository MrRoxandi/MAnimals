package dev.roxandi.manimals.engine.expr

// A text of the host is only compared, a longer one is a mistake.
private const val MAX_TEXT = 1_024

/**
 * The only object an expression can see (R-EXP-03), and the only class whose methods JEXL may call. Read only.
 * Every value passes here, so that nothing but finite numbers, Booleans and Strings ever reaches JEXL.
 * A missing or a wrong value is an error, not a null that `!` would turn into true.
 */
class AnimalView internal constructor(
    private val calls: List<FunctionSignature>,
    private val curves: Map<String, Curve>,
    private val context: ConditionContext,
) {
    fun call(
        index: Int,
        vararg args: Any,
    ): Any {
        val word = calls[index]

        fun number(i: Int) = args[i] as Double
        return when (word.name) {
            "random" -> context.random.nextDouble()
            "clamp" -> number(0).coerceIn(number(1), number(2))
            "lerp" -> number(0) + (number(1) - number(0)) * number(2)
            "min" -> minOf(number(0), number(1))
            "max" -> maxOf(number(0), number(1))
            "curve" -> curves.getValue(args[0] as String).at(number(1))
            else -> checked(word, context.value(word.name, args.toList()))
        }
    }

    fun num(value: Any): Double {
        val number = if (value is String) value.toDoubleOrNull() else value as? Double
        return requireNotNull(number?.takeIf { it.isFinite() }) { "not a number" }
    }

    fun bool(value: Any): Boolean = requireNotNull(value as? Boolean) { "not true or false" }

    fun between(
        value: Double,
        from: Double,
        to: Double,
    ): Boolean = value >= from && value <= to

    private fun checked(
        word: FunctionSignature,
        value: Any?,
    ): Any {
        val clean =
            when (value) {
                is Number -> value.toDouble().takeIf { it.isFinite() }
                is Boolean -> value
                is String -> value.takeIf { it.length <= MAX_TEXT }
                else -> null
            }
        val fits =
            when (word.result) {
                ExprType.NUMBER -> clean is Double
                ExprType.BOOL -> clean is Boolean
                ExprType.TEXT -> clean is String
                else -> true
            }
        return requireNotNull(clean?.takeIf { fits }) { "no ${word.result.name.lowercase()} value of ${word.name}" }
    }
}
