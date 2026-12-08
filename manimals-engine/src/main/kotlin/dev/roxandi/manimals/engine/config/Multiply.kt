package dev.roxandi.manimals.engine.config

import java.math.BigDecimal

private val HUNDRED = BigDecimal(100)

/**
 * [inherited] times [factor]: a number, a speed or density (the amount, not the time or radius), a duration,
 * a range (both ends) or a percent. Null when the value cannot be multiplied, or when the result would be a part
 * of a tick or a chance over 100%: both are refused rather than rounded.
 */
internal fun multiply(
    inherited: ScalarNode,
    factor: BigDecimal,
    pos: SourcePos,
): ScalarNode? {
    val isNumber = inherited.type == ScalarType.INT || inherited.type == ScalarType.FLOAT
    val text = if (isNumber) times(inherited.value, factor) else multiplyText(inherited, factor)
    return text?.let {
        val type =
            when {
                !isNumber -> ScalarType.STRING
                '.' in it -> ScalarType.FLOAT
                else -> ScalarType.INT
            }
        ScalarNode(it, type, pos)
    }
}

private fun multiplyText(
    node: ScalarNode,
    factor: BigDecimal,
): String? {
    val read = ValueParser(mutableListOf())
    val text = node.value
    val numbers = read.numberRange(node)
    val durations = read.durationRange(node)
    return when {
        read.rate(node) != null || read.density(node) != null -> {
            times(text.substringBefore('/'), factor)?.let { it + "/" + text.substringAfter('/') }
        }

        numbers != null -> {
            joined(times(text.substringBefore(".."), factor), times(text.substringAfter(".."), factor))
        }

        durations != null -> {
            joined(times(durations.from, factor), times(durations.to, factor))
        }

        text.endsWith('%') && read.chance(node) != null -> {
            times(text.dropLast(1), factor)?.takeIf { it.toBigDecimal() <= HUNDRED }?.let { "$it%" }
        }

        else -> {
            read.duration(node)?.let { times(it, factor) }
        }
    }
}

private fun joined(
    from: String?,
    to: String?,
) = if (from == null || to == null) null else "$from..$to"

// Decimal arithmetic, so that 0.1 * 3 is 0.3. Going through a double keeps the length of the result bounded.
private fun times(
    number: String,
    factor: BigDecimal,
): String? {
    val value = number.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    val product = BigDecimal.valueOf(value) * factor
    return product.takeIf { it.toDouble().isFinite() }?.stripTrailingZeros()?.toPlainString()
}

private fun times(
    ticks: Ticks,
    factor: BigDecimal,
): String? {
    val product = BigDecimal(ticks.value) * factor
    val whole = product.stripTrailingZeros().scale() <= 0 && product <= BigDecimal(Long.MAX_VALUE)
    return if (whole) Ticks(product.toLong()).format() else null
}
