package dev.roxandi.manimals.core.simulation

import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.TimeUnit
import dev.roxandi.manimals.engine.config.ValueParser

private const val FULL_RADIUS = 32.0
private const val SIMPLE_RADIUS = 96.0
private const val SIMPLE_EVERY = 20L
private const val SLEEPING_EVERY = 1_200L
private const val SLEEPING_CHECK = 20L
private const val FULL_CHECK = 10L
private const val MAX_ANIMALS = 64
private const val MAX_MILLIS = 4.0
private const val MAX_SKIP = 40L
private val CATCH_UP_MAX = 3 * TimeUnit.GAME_DAY.ticks

/** The `simulation` section of `config.yml`: the levels of detail, the tick budget and the catch-up limit. */
public data class SimulationSettings(
    public val lod: LodSettings = LodSettings(),
    public val budget: BudgetSettings = BudgetSettings(),
    /** The longest catch-up after a load, in game ticks (R-SIM-05). */
    public val catchUpMax: Long = CATCH_UP_MAX,
)

/** The levels of detail, by distance to the nearest player, in blocks and in server ticks. */
public data class LodSettings(
    /** Within this distance an animal runs at full detail (R-SIM-01). */
    public val fullRadius: Double = FULL_RADIUS,
    /** Within this distance it runs simplified (R-SIM-02); further away it sleeps (R-SIM-03). */
    public val simpleRadius: Double = SIMPLE_RADIUS,
    /** Server ticks between the decisions of a simplified animal. */
    public val simpleEvery: Long = SIMPLE_EVERY,
    /** Server ticks between the needs and mood of a sleeping animal (a minute by default). */
    public val sleepingEvery: Long = SLEEPING_EVERY,
    /** Server ticks between two looks for a player near a sleeping animal; this is how fast it wakes. */
    public val sleepingCheck: Long = SLEEPING_CHECK,
    /** Server ticks between two looks for the players near an animal at full detail; the decisions run every tick. */
    public val fullCheck: Long = FULL_CHECK,
) {
    /** The level for the nearest player at [distance]; no player at all is an infinite distance. */
    public fun level(distance: Double): Lod =
        when {
            distance <= fullRadius -> Lod.FULL
            distance <= simpleRadius -> Lod.SIMPLE
            else -> Lod.SLEEPING
        }

    /** Server ticks between two serves of an animal at [lod]. Full detail is served every tick. */
    public fun every(lod: Lod): Long =
        when (lod) {
            Lod.FULL -> 1L
            Lod.SIMPLE -> simpleEvery
            Lod.SLEEPING -> sleepingCheck
        }
}

/** What one server tick may spend on the animals; the animals overdue by [maxSkip] ticks are served anyway. */
public data class BudgetSettings(
    /** Animals served in one server tick, not counting the overdue ones. */
    public val maxAnimals: Int = MAX_ANIMALS,
    /** Milliseconds one server tick may spend on the animals, not counting the overdue ones. */
    public val maxMillis: Double = MAX_MILLIS,
    /** A due animal that was passed over this many times is served at once (R-SIM-04). */
    public val maxSkip: Long = MAX_SKIP,
)

/** What `/ma debug lod` shows: the animals by level, and what the last tick served and spent. */
public data class LodStatus(
    public val counts: Map<Lod, Int>,
    public val served: Int,
    public val millis: Double,
    public val budget: BudgetSettings,
)

/** A key that is absent or wrong keeps its default; a wrong one is reported. */
internal fun simulationSettings(
    settings: MapNode?,
    diagnostics: MutableList<Diagnostic>,
): SimulationSettings {
    val section = settings?.get("simulation") as? MapNode ?: return SimulationSettings()
    val defaults = SimulationSettings()
    val lod = Section(section["lod"] as? MapNode, "simulation.lod", diagnostics)
    val budget = Section(section["budget"] as? MapNode, "simulation.budget", diagnostics)
    val catchUp = Section(section["catchup"] as? MapNode, "simulation.catchup", diagnostics)
    val lodDefaults = defaults.lod
    val budgetDefaults = defaults.budget
    return SimulationSettings(
        lod =
            LodSettings(
                fullRadius = lod.number("full_radius", lodDefaults.fullRadius),
                simpleRadius = lod.number("simple_radius", lodDefaults.simpleRadius),
                simpleEvery = lod.ticks("simple_every", lodDefaults.simpleEvery),
                sleepingEvery = lod.ticks("sleeping_every", lodDefaults.sleepingEvery),
                sleepingCheck = lod.ticks("sleeping_check", lodDefaults.sleepingCheck),
                fullCheck = lod.ticks("full_check", lodDefaults.fullCheck),
            ),
        budget =
            BudgetSettings(
                maxAnimals = budget.number("max_animals", budgetDefaults.maxAnimals.toDouble()).toInt(),
                maxMillis = budget.number("max_ms", budgetDefaults.maxMillis),
                maxSkip = budget.number("max_skip", budgetDefaults.maxSkip.toDouble()).toLong(),
            ),
        catchUpMax = catchUp.ticks("max", defaults.catchUpMax),
    )
}

private class Section(
    private val node: MapNode?,
    private val path: String,
    private val diagnostics: MutableList<Diagnostic>,
) {
    private val values = ValueParser(diagnostics)

    fun number(
        key: String,
        default: Double,
    ): Double {
        val raw = node?.get(key) ?: return default
        val value = (raw as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
        return value
            ?: default.also {
                diagnostics +=
                    Diagnostic(DiagnosticCode.WRONG_VALUE, "$path.$key is a number from 0", raw.pos)
            }
    }

    fun ticks(
        key: String,
        default: Long,
    ): Long {
        val raw = node?.get(key) ?: return default
        return values.duration(raw)?.value?.takeIf { it > 0 } ?: default
    }
}
