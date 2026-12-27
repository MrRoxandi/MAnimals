package dev.roxandi.manimals.modules.products.domain

/**
 * A product that comes on a timer (R-PRD-03): one product for every [everyTicks] game ticks of the animal. The rest of
 * a period is kept, so a catch-up over many ticks gives the products the ticks would have given (R-SIM-06).
 */
public class ProductTimer(
    public val everyTicks: Long,
) {
    init {
        require(everyTicks > 0) { "a timer needs a period of at least one tick" }
    }

    internal var progress = 0L
        private set

    /** The number of products due after [elapsed] game ticks. */
    public fun step(elapsed: Long): Int {
        progress += elapsed
        val due = progress / everyTicks
        progress %= everyTicks
        return due.toInt()
    }
}

/**
 * The cooldown of an action such as milking or shearing (R-PRD-03): an action gives a product at most once per
 * [ticks] game ticks. [tick] counts the time that passed; [take] spends the cooldown when it is over.
 */
public class Cooldown(
    public val ticks: Long,
) {
    init {
        require(ticks >= 0) { "a cooldown cannot be negative" }
    }

    // Keep counting after the old period ends: reload may increase it before the next action.
    internal var sinceAction = Long.MAX_VALUE
        private set

    /** The time that passed since the last action. */
    public fun tick(elapsed: Long) {
        sinceAction += elapsed.coerceIn(0L, Long.MAX_VALUE - sinceAction)
    }

    /** True and the cooldown starts again when the action may give a product now; false while it is cooling. */
    public fun take(): Boolean = take(ticks)

    internal fun take(duration: Long): Boolean {
        require(duration >= 0) { "a cooldown cannot be negative" }
        if (sinceAction < duration) return false
        sinceAction = 0L
        return true
    }
}

/**
 * The average of a value over a period, weighted by game ticks (R-PRD-03: the satisfaction over the period). The
 * period starts again after [reset], which a product does.
 */
public class Average {
    private var weighted = 0.0
    internal var span = 0L
        private set

    /** The value [value] held for [ticks] game ticks. */
    public fun add(
        value: Double,
        ticks: Long,
    ) {
        if (ticks <= 0) return
        weighted += value * ticks
        span += ticks
    }

    /** The average of the period, or null while no time passed. */
    public fun mean(): Double? = if (span == 0L) null else weighted / span

    /** Starts a new period. */
    public fun reset() {
        weighted = 0.0
        span = 0L
    }
}
