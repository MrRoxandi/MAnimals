@file:Suppress("MagicNumber")

package dev.roxandi.manimals.modules.taming.domain

import dev.roxandi.manimals.api.BondReasons
import java.util.UUID
import kotlin.math.ceil

internal const val DAY = 24_000L
internal const val MAX_TRUST = 100.0

/** The numbers of R-TAME-02 … R-TAME-07; the defaults are the ones of `config.yml` under `taming`. */
internal data class TamingRules(
    val feedingBase: Double = 0.25,
    val feedingMax: Double = 0.9,
    val breakingDifficulty: Double = 3.0,
    val breakingWindow: Long = 100,
    val startTrust: Double = 10.0,
    val treatGain: Double = 2.0,
    val treatCooldown: Long = 6_000,
    val hitPenalty: Double = 10.0,
    val absenceGrace: Long = 3 * DAY,
    val absenceDecay: Double = 5.0,
    val hungerBelow: Double = 30.0,
    val hungerDecay: Double = 3.0,
    val fleeThreshold: Double = 15.0,
    val fleeChance: Double = 0.1,
)

/** What an animal remembers of its bond with a player. */
internal data class TamingState(
    val owner: UUID? = null,
    val trust: Double = 0.0,
    val lastCheck: Long = 0,
    val absentSince: Long = -1,
    val lastTreat: Long = -1,
    val breakCount: Int = 0,
    val breakAt: Long = -1,
    val fleeDay: Long = -1,
    val lastHit: Long = -1,
    val imprintDone: Boolean = false,
)

/** R-TAME-02: the chance of one favourite mouthful; [hunger] is how sharp the need is, 1 when critical. */
internal fun feedingChance(
    rules: TamingRules,
    docility: Double,
    hunger: Double,
): Double = (rules.feedingBase * (0.5 + docility) * (0.5 + hunger)).coerceIn(0.0, rules.feedingMax)

/** R-TAME-03: how many holds in a row break the animal in. */
internal fun breakingHolds(
    rules: TamingRules,
    docility: Double,
): Int = ceil(rules.breakingDifficulty * (1.5 - docility)).toInt().coerceAtLeast(1)

/** One hold of the breaking game: the holds must follow each other within the window; true when the animal gives in. */
internal fun hold(
    state: TamingState,
    now: Long,
    rules: TamingRules,
    docility: Double,
): Pair<TamingState, Boolean> {
    val count = if (state.breakAt >= 0 && now - state.breakAt <= rules.breakingWindow) state.breakCount + 1 else 1
    return if (count >= breakingHolds(rules, docility)) {
        state.copy(breakCount = 0, breakAt = -1) to true
    } else {
        state.copy(breakCount = count, breakAt = now) to false
    }
}

/** R-TAME-04: the chance of a capture tool; [healthShare] is the health of the target from 0 to 1. */
internal fun captureChance(
    base: Double,
    healthShare: Double,
    modifier: Double = 1.0,
): Double = (base * (1 - healthShare.coerceIn(0.0, 1.0)) * modifier).coerceIn(0.0, 1.0)

/** R-TAME-05: a treat or a caress; null while the cooldown against farming runs. */
internal fun treat(
    state: TamingState,
    now: Long,
    rules: TamingRules,
): TamingState? =
    if (state.lastTreat >= 0 && now - state.lastTreat < rules.treatCooldown) {
        null
    } else {
        state.copy(trust = (state.trust + rules.treatGain).coerceAtMost(MAX_TRUST), lastTreat = now)
    }

/** R-TAME-05: a blow of the owner. */
internal fun beaten(
    state: TamingState,
    now: Long,
    rules: TamingRules,
): TamingState = state.copy(trust = (state.trust - rules.hitPenalty).coerceAtLeast(0.0), lastHit = now)

internal data class Upkeep(
    val state: TamingState,
    val reason: String?,
    val flees: Boolean,
)

/**
 * R-TAME-05 and R-TAME-07 since the last check: hunger and a long absence of the owner lower the trust, and a
 * hungry or beaten animal without trust may run away once a day. [roll] gives the number of a day from 0 to 1.
 */
@Suppress("CyclomaticComplexMethod")
internal fun upkeep(
    state: TamingState,
    now: Long,
    ownerOnline: Boolean,
    satisfaction: Double,
    rules: TamingRules,
    roll: (Long) -> Double,
): Upkeep {
    if (state.owner == null) return Upkeep(state, null, false)
    val elapsed = (now - state.lastCheck).coerceAtLeast(0)
    val absentSince =
        if (ownerOnline) {
            -1
        } else if (state.absentSince < 0) {
            state.lastCheck
        } else {
            state.absentSince
        }
    val absence =
        if (ownerOnline) 0.0 else (now - maxOf(state.lastCheck, absentSince + rules.absenceGrace)).coerceAtLeast(0)
    val hungry = satisfaction < rules.hungerBelow
    val absenceLoss = absence.toDouble() / DAY * rules.absenceDecay
    val hungerLoss = if (hungry) elapsed.toDouble() / DAY * rules.hungerDecay else 0.0
    val trust = (state.trust - absenceLoss - hungerLoss).coerceAtLeast(0.0)
    val reason =
        when {
            absenceLoss <= 0.0 && hungerLoss <= 0.0 -> null
            absenceLoss >= hungerLoss -> BondReasons.ABSENCE
            else -> BondReasons.HUNGER
        }
    val day = now / DAY
    val check = day > state.fleeDay
    val flees =
        check && trust < rules.fleeThreshold && (hungry || (state.lastHit >= 0 && now - state.lastHit < DAY)) &&
            roll(day) < rules.fleeChance
    val next =
        state.copy(
            trust = trust,
            lastCheck = now,
            absentSince = absentSince,
            fleeDay = if (check) day else state.fleeDay,
        )
    return Upkeep(next, reason, flees)
}
