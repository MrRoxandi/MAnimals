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
        val sessions = BreakingSessions()
        val animal = UUID(0, 2)

        fun hold(now: Long) = sessions.hold(animal, owner, 1, now, rules.breakingWindow, 3)

        assertEquals(Hold.HOLDING, hold(0))
        assertEquals(Hold.HOLDING, hold(50))
        assertEquals(Hold.HOLDING, hold(500))
        assertEquals(Hold.HOLDING, hold(520))
        assertEquals(Hold.READY, hold(540))
        assertEquals(Hold.COOLDOWN, hold(541))
        assertEquals(Hold.HOLDING, hold(640))
    }

    @Test
    @Tag("R-TAME-03")
    fun `only the same player and live body can continue and cooldown survives a switch`() {
        val sessions = BreakingSessions()
        val animal = UUID(0, 2)
        val other = UUID(0, 3)
        assertEquals(Hold.HOLDING, sessions.hold(animal, owner, 1, 0, 5, 2))
        assertEquals(Hold.HOLDING, sessions.hold(animal, other, 1, 1, 5, 2))
        assertEquals(Hold.HOLDING, sessions.hold(animal, other, 2, 2, 5, 2))
        assertEquals(Hold.READY, sessions.hold(animal, other, 2, 7, 5, 2))
        sessions.interrupt(animal, other)
        sessions.quit(other)
        assertEquals(Hold.COOLDOWN, sessions.hold(animal, owner, 2, 8, 5, 2))
        assertEquals(Hold.READY, sessions.hold(UUID(0, 4), owner, 3, 8, 5, 1))
        sessions.clear()
        assertEquals(Hold.HOLDING, sessions.hold(animal, owner, 2, 9, 5, 2))
        sessions.interrupt(animal, other)
        assertEquals(Hold.READY, sessions.hold(animal, owner, 2, 10, 5, 2))
    }

    @Test
    @Tag("R-TAME-03")
    fun `a later click in another region cannot hide an expired attempt`() {
        val sessions = BreakingSessions()
        val animal = UUID(0, 2)
        sessions.hold(UUID(0, 3), owner, 1, 21, 5, 2)
        sessions.hold(animal, owner, 2, 20, 5, 2)
        assertEquals(Hold.HOLDING, sessions.hold(animal, owner, 2, 26, 5, 2))
    }

    @Test
    @Tag("R-TAME-03")
    fun `even a zero window prevents another completion in the same tick`() {
        val sessions = BreakingSessions()
        val animal = UUID(0, 2)
        assertEquals(Hold.READY, sessions.hold(animal, owner, 1, 0, 0, 1))
        assertEquals(Hold.COOLDOWN, sessions.hold(animal, owner, 1, 0, 0, 1))
        assertEquals(Hold.READY, sessions.hold(animal, owner, 1, 1, 0, 1))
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
