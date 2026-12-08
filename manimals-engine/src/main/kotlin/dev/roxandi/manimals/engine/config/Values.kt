package dev.roxandi.manimals.engine.config

import dev.roxandi.manimals.engine.time.TICKS_PER_GAME_DAY

private const val TICKS_PER_SECOND = 20L
private const val TICKS_PER_MINUTE = 60 * TICKS_PER_SECOND
private const val TICKS_PER_HOUR = 60 * TICKS_PER_MINUTE
private const val TICKS_PER_DAY = 24 * TICKS_PER_HOUR

/** Units of a duration (R-CFG-09). Real time at 20 ticks per second (R-TIME-02); `gd` is a game day. */
enum class TimeUnit(
    val symbol: String,
    val ticks: Long,
) {
    // The order is the preference of Ticks.format. TODO(Q-26): `d` is a real day, also for ages and pregnancy.
    DAY("d", TICKS_PER_DAY),
    HOUR("h", TICKS_PER_HOUR),
    GAME_DAY("gd", TICKS_PER_GAME_DAY),
    MINUTE("m", TICKS_PER_MINUTE),
    SECOND("s", TICKS_PER_SECOND),
    TICK("t", 1),
}

/** A duration in server ticks, not negative. */
@JvmInline
value class Ticks(
    val value: Long,
) : Comparable<Ticks> {
    override fun compareTo(other: Ticks): Int = value.compareTo(other.value)

    /** The shortest config text of this duration. */
    fun format(): String {
        val unit = TimeUnit.entries.firstOrNull { value != 0L && value % it.ticks == 0L } ?: TimeUnit.TICK
        return "${value / unit.ticks}${unit.symbol}"
    }
}

/** [amount] every [per] of real time, such as `4/h`. */
data class Rate(
    val amount: Double,
    val per: Ticks,
) {
    val perTick: Double get() = amount / per.value

    fun format(): String {
        val unit = TimeUnit.entries.firstOrNull { it.ticks == per.value }
        return "${amount.toString().removeSuffix(".0")}/${unit?.symbol ?: per.format()}"
    }
}

/** [count] within [radius] blocks, such as `6/4b`. */
data class Density(
    val count: Double,
    val radius: Double,
)

/** `from..to`, both ends included; a value inside is picked at the time of use. */
data class ValueRange<T : Comparable<T>>(
    val from: T,
    val to: T,
)

sealed interface Distribution {
    data class Normal(
        val mean: Double,
        val deviation: Double,
    ) : Distribution

    data class Weighted(
        val weights: Map<String, Double>,
    ) : Distribution
}

/** `provider:id` of an item or a loot table; the id may contain further colons. */
data class ProvidedId(
    val provider: String,
    val id: String,
)

/** The text of a `=…` formula without the `=`, compiled later by the expression engine. */
data class Formula(
    val source: String,
)
