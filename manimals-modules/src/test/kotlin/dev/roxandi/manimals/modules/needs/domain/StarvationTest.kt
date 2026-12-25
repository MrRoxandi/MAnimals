package dev.roxandi.manimals.modules.needs.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class StarvationTest {
    private val rules = WeightRules()

    @Test
    @Tag("R-NEED-03")
    fun `a fed animal keeps its weight and takes no damage`() {
        val state = Starvation.step(1.0, hunger = 80.0, thirst = 80.0, elapsed = 72_000, rules = rules)
        assertEquals(1.0, state.weight)
        assertEquals(0.0, state.damage)
    }

    @Test
    @Tag("R-NEED-03")
    fun `hunger at zero loses weight for a day`() {
        val day = Starvation.TICKS_PER_DAY.toLong()
        assertEquals(0.8, Starvation.step(1.0, 0.0, 80.0, day, rules).weight, 1e-9)
        // The same loss is spread over the ticks, so a catch-up equals that many ticks.
        val tenth = Starvation.step(1.0, 0.0, 80.0, day / 10, rules).weight
        assertEquals(1.0 - 10 * (1.0 - tenth), Starvation.step(1.0, 0.0, 80.0, day, rules).weight, 1e-9)
    }

    @Test
    @Tag("R-SIM-06")
    fun `only the time after reaching minimum weight costs health`() {
        val result = Starvation.step(0.625, 0.0, 80.0, 1_728_000, rules.copy(lossPerDay = 0.25))
        assertEquals(0.5, result.weight)
        assertEquals(12.0, result.damage)
    }

    @Test
    @Tag("R-NEED-03")
    fun `disabled decay and weight loss preserve positive reserves`() {
        assertEquals(0.0, NeedDecay.emptyTicks(5.0, 0.0, 72_000))
        assertEquals(72_000.0, NeedDecay.emptyTicks(0.0, 0.0, 72_000))
        val fixed = rules.copy(lossPerDay = 0.0)
        assertEquals(BodyState(0.6, 0.0), Starvation.step(0.6, 0.0, 80.0, 72_000, fixed))
        assertEquals(BodyState(0.5, 1.0), Starvation.step(0.5, 0.0, 80.0, 72_000, fixed))
    }

    @Test
    @Tag("R-NEED-03")
    fun `the weight never falls below the minimum`() {
        val state = Starvation.step(0.6, 0.0, 80.0, 100 * Starvation.TICKS_PER_DAY.toLong(), rules)
        assertEquals(rules.minimum, state.weight)
    }

    @Test
    @Tag("R-NEED-03")
    fun `at the minimum weight hunger hurts at once per hour`() {
        val hour = Starvation.TICKS_PER_HOUR.toLong()
        val state = Starvation.step(rules.minimum, 0.0, 80.0, hour, rules)
        assertEquals(rules.starveDamagePerHour, state.damage, 1e-9)
        // Above the minimum only the weight goes.
        assertEquals(0.0, Starvation.step(0.9, 0.0, 80.0, hour, rules).damage)
    }

    @Test
    @Tag("R-NEED-04")
    fun `thirst at zero hurts more than hunger and at any weight`() {
        val hour = Starvation.TICKS_PER_HOUR.toLong()
        val state = Starvation.step(0.9, 80.0, 0.0, hour, rules)
        assertEquals(rules.thirstDamagePerHour, state.damage, 1e-9)
        assertEquals(0.9, state.weight)
    }

    @Test
    @Tag("R-PRE-01")
    fun `the mortality multiplier of the preset scales every damage`() {
        val hour = Starvation.TICKS_PER_HOUR.toLong()
        val hardcore = rules.copy(mortality = 2.0)
        assertEquals(
            Starvation.step(0.5, 0.0, 80.0, hour, hardcore).damage,
            Starvation.step(0.5, 0.0, 80.0, hour, rules).damage * 2,
            1e-9,
        )
    }

    @Test
    @Tag("R-SIM-06")
    fun `a catch-up over n ticks gives the same body as n ticks`() {
        val ticks = 50_000L
        val once = Starvation.step(0.75, 0.0, 80.0, ticks, rules)
        var weight = 0.75
        var damage = 0.0
        repeat(ticks.toInt()) {
            val step = Starvation.step(weight, 0.0, 80.0, 1, rules)
            weight = step.weight
            damage += step.damage
        }
        assertEquals(weight, once.weight, 1e-9)
        assertEquals(damage, once.damage, 1e-9)
    }
}
