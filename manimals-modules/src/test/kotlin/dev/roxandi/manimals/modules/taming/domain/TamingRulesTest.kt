package dev.roxandi.manimals.modules.taming.domain

import dev.roxandi.manimals.api.BondReasons
import dev.roxandi.manimals.engine.random.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

class TamingRulesTest {
    private val rules = TamingRules()
    private val owner = UUID(0, 1)

    @Test
    @Tag("R-TAME-02")
    fun `the feeding chance follows docility and hunger and is capped`() {
        assertEquals(0.25 * 1.0 * 1.0, feedingChance(rules, 0.5, 0.5), 1e-9)
        assertEquals(0.25 * 1.5 * 1.5, feedingChance(rules, 1.0, 1.0), 1e-9)
        assertEquals(0.9, feedingChance(rules.copy(feedingBase = 5.0), 1.0, 1.0))
        assertEquals(0.0, feedingChance(rules.copy(feedingBase = 0.0), 1.0, 1.0))
    }

    @Test
    @Tag("S-11")
    fun `ten thousand mouthfuls tame as often as the formula says`() {
        val chance = feedingChance(rules, 0.7, 0.8)
        val random = SeededRandom(11)
        val tamed = (1..10_000).count { random.nextDouble() < chance }
        assertEquals(chance, tamed / 10_000.0, 0.02)
    }

    @Test
    @Tag("R-TAME-03")
    fun `a docile animal needs fewer holds and the holds must follow each other`() {
        assertEquals(3, breakingHolds(rules, 0.5))
        assertEquals(5, breakingHolds(rules, 0.0))
        assertEquals(1, breakingHolds(rules.copy(breakingDifficulty = 0.0), 0.5))
        var state = TamingState()
        var done = false
        for (now in listOf(0L, 50L)) {
            hold(state, now, rules, 0.5).also {
                state = it.first
                done = it.second
            }
        }
        assertFalse(done)
        // The window passed: the count starts again.
        hold(state, 500, rules, 0.5).also {
            state = it.first
            done = it.second
        }
        assertFalse(done)
        assertEquals(1, state.breakCount)
        hold(state, 520, rules, 0.5).also {
            state = it.first
            done = it.second
        }
        hold(state, 540, rules, 0.5).also {
            state = it.first
            done = it.second
        }
        assertTrue(done)
        assertEquals(0, state.breakCount)
    }

    @Test
    @Tag("R-TAME-04")
    fun `a capture is likelier against a hurt animal`() {
        assertEquals(0.3, captureChance(0.6, 0.5), 1e-9)
        assertEquals(0.0, captureChance(0.6, 1.0))
        assertEquals(0.6, captureChance(0.6, -1.0))
        assertEquals(1.0, captureChance(0.9, 0.0, 5.0))
    }

    @Test
    @Tag("R-TAME-05")
    fun `treats raise trust only after the cooldown`() {
        val tamed = TamingState(owner = owner, trust = 99.0)
        val first = checkNotNull(treat(tamed, 100, rules))
        assertEquals(MAX_TRUST, first.trust)
        assertNull(treat(first, 100 + rules.treatCooldown - 1, rules))
        assertEquals(MAX_TRUST, treat(first, 100 + rules.treatCooldown, rules)?.trust)
        assertEquals(50.0 + rules.treatGain, treat(TamingState(trust = 50.0), 0, rules)?.trust)
    }

    @Test
    @Tag("R-TAME-05")
    fun `a blow lowers trust and is remembered`() {
        val hit = beaten(TamingState(owner = owner, trust = 5.0), 40, rules)
        assertEquals(0.0, hit.trust)
        assertEquals(40L, hit.lastHit)
        assertEquals(40.0, beaten(TamingState(trust = 50.0), 0, rules).trust)
    }

    @Test
    @Tag("R-TAME-05")
    fun `trust falls after the owner has been away for longer than the grace`() {
        val state = TamingState(owner = owner, trust = 50.0, lastCheck = 0)
        val away = upkeep(state, 3 * DAY, false, 100.0, rules) { 1.0 }
        assertEquals(50.0, away.state.trust)
        assertEquals(0L, away.state.absentSince)
        assertNull(away.reason)
        val later = upkeep(away.state, 5 * DAY, false, 100.0, rules) { 1.0 }
        assertEquals(40.0, later.state.trust, 1e-9)
        assertEquals(BondReasons.ABSENCE, later.reason)
        // The owner is back: the absence is forgotten.
        val back = upkeep(later.state, 6 * DAY, true, 100.0, rules) { 1.0 }
        assertEquals(-1L, back.state.absentSince)
        assertEquals(40.0, back.state.trust, 1e-9)
        // A long absence between two checks only counts what is past the grace.
        val skipped = upkeep(state, 4 * DAY, false, 100.0, rules) { 1.0 }
        assertEquals(45.0, skipped.state.trust, 1e-9)
    }

    @Test
    @Tag("R-TAME-05")
    fun `hunger lowers trust`() {
        val state = TamingState(owner = owner, trust = 50.0)
        val hungry = upkeep(state, DAY, true, 10.0, rules) { 1.0 }
        assertEquals(47.0, hungry.state.trust, 1e-9)
        assertEquals(BondReasons.HUNGER, hungry.reason)
        assertEquals(50.0, upkeep(state, DAY, true, 90.0, rules) { 1.0 }.state.trust)
        assertEquals(
            0.0,
            upkeep(state.copy(trust = 1.0), 30 * DAY, true, 0.0, rules.copy(fleeChance = 0.0)) {
                1.0
            }.state.trust,
        )
    }

    @Test
    @Tag("R-TAME-07")
    fun `a hungry or beaten animal without trust may run away once a day`() {
        val state = TamingState(owner = owner, trust = 5.0)
        assertTrue(upkeep(state, DAY, true, 0.0, rules) { 0.0 }.flees)
        assertFalse(upkeep(state, DAY, true, 0.0, rules) { 0.5 }.flees)
        assertFalse(upkeep(state, DAY, true, 100.0, rules) { 0.0 }.flees)
        assertFalse(upkeep(state.copy(trust = 90.0), DAY, true, 0.0, rules.copy(hungerDecay = 0.0)) { 0.0 }.flees)
        val beaten = state.copy(lastHit = DAY - 10)
        assertTrue(upkeep(beaten, DAY, true, 100.0, rules) { 0.0 }.flees)
        assertFalse(upkeep(state.copy(lastHit = 0), 2 * DAY, true, 100.0, rules) { 0.0 }.flees)
        // The day was checked already.
        val checked = upkeep(state, DAY, true, 0.0, rules) { 1.0 }.state
        assertFalse(upkeep(checked, DAY + 5, true, 0.0, rules) { 0.0 }.flees)
        assertTrue(upkeep(checked, 2 * DAY, true, 0.0, rules) { 0.0 }.flees)
    }

    @Test
    fun `a wild animal is left alone`() {
        val wild = TamingState()
        assertEquals(wild, upkeep(wild, 10 * DAY, false, 0.0, rules) { 0.0 }.state)
    }
}
