package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.testkit.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class EvaluationTest {
    private val compiling = Compiling()

    private fun check(
        source: String,
        values: Map<String, Any?>,
    ): Boolean = compiling.condition(source)!!.test(FakeContext(values))

    private fun number(
        source: String,
        values: Map<String, Any?> = emptyMap(),
    ): Double = compiling.formula(source)!!.evaluateGame(FakeContext(values), -1.0)

    @Test
    @Tag("R-EXP-02")
    fun `words and operators give the expected values`() {
        val values =
            mapOf(
                "need(hunger)" to 0.8,
                "night" to true,
                "mood" to "fear",
                "ridden" to false,
                "block_below" to "grass_block",
                "state_time" to 600L,
                "light" to 7,
                "near(#predator, 16.0)" to true,
                "near(minecraft:fox, 4.0)" to true,
                "holding(#grain)" to true,
                "holding(minecraft:apple)" to true,
                "var(count)" to 3,
                "var(name)" to "bob",
                "var(flag)" to true,
                "papi(%x%)" to "12",
            )
        listOf(
            "night & need(hunger) > 0.6",
            "mood in [fear, anger] & !ridden",
            "block_below in [grass_block, tall_grass]",
            "!(mood =~ [calm]) & mood !~ [calm] & mood != calm",
            "state_time >= 30s & state_time in 20s..40s",
            "light = 7 & light in [7, 8] & !(light in 8..9)",
            "near(#predator, 16) & near(minecraft:fox, 4)",
            "holding(#grain) & holding(minecraft:apple)",
            "var(count) = 3 & var(name) = bob & var(flag) & var(count) in 1..3 & var(count) > 2",
            "papi('%x%') > 5 & papi('%x%') = '12'",
            "(night ? 1 : 2) < 2",
            "mood = \"fear\" and not ridden or false",
        ).forEach { assertTrue(check(it, values), it) }
        assertFalse(check("mood = calm | ridden", values))
        assertEquals(1.3, number("0.8 + state_time / 60s", values), 1e-9)
        assertEquals(0.5, number("1.0 / 2"))
        assertEquals(1.0, number("5 % 2"))
        assertEquals(0.5, number("clamp(2, 0, 0.5)"))
        assertEquals(5.0, number("lerp(0, 10, 0.5)"))
        assertEquals(3.0, number("min(1, 2) + max(1, 2) - -0"))
        assertEquals(1.0E30, number("1e30"))
        assertEquals(1.0E-7, number("0.0000001"))
        assertEquals(2.0, number("var(count) - 1", values))
        assertEquals(9.0, number("curve(bite, 2) + 1"))
        assertEquals(emptyList<Any>(), compiling.warnings)
    }

    @Test
    fun `only what is needed is asked`() {
        val context = FakeContext(mapOf("night" to false))
        assertFalse(compiling.condition("night & sheltered")!!.test(context))
        assertEquals(listOf("night"), context.asked)
    }

    @Test
    @Tag("R-EXP-07")
    fun `random comes from the source of the animal and a range draws once`() {
        val expected = SeededRandom(7)
        val first = expected.nextDouble()
        val second = expected.nextDouble()
        val context = FakeContext(random = SeededRandom(7))
        val formula = compiling.formula("random()")!!
        assertEquals(first, formula.evaluateGame(context, -1.0))
        assertEquals(second, formula.evaluateGame(context, -1.0))

        val range = compiling.condition("random() in $first..$first")!!
        assertTrue(range.test(FakeContext(random = SeededRandom(7))))
    }

    @Test
    @Tag("R-EXP-06")
    fun `a failed evaluation gives the fallback and warns once a minute`() {
        val condition = compiling.condition("1 / light > 0")!!
        val zero = FakeContext(mapOf("light" to 0))
        repeat(100) { assertFalse(condition.test(zero)) }
        compiling.clock.advanceTicks(1199)
        assertFalse(condition.test(zero))
        assertEquals(1, compiling.warnings.size)
        assertTrue("1 / light > 0" in compiling.warnings[0] && AT.toString() in compiling.warnings[0])
        compiling.clock.advanceTicks(1)
        assertFalse(condition.test(zero))
        assertEquals(2, compiling.warnings.size)
    }

    @Test
    @Tag("R-EXP-06")
    fun `a missing value, a wrong value and an overflow are failures too`() {
        // A negation of nothing must not become true.
        assertFalse(check("!night", emptyMap()))
        assertFalse(check("var(x) != 1", emptyMap()))
        assertFalse(check("var(flag)", mapOf("var(flag)" to "yes")))
        assertFalse(check("var(flag) = 1 | var(n) > 1", mapOf("var(flag)" to 0, "var(n)" to "many")))
        assertFalse(check("night", mapOf("night" to 1)))
        assertEquals(-1.0, number("5 % light", mapOf("light" to 0)))
        assertEquals(-1.0, number("1e308 * 10"))
        assertEquals(-1.0, number("var(x)", mapOf("var(x)" to true)))
        assertEquals(-1.0, number("trust", mapOf("trust" to Double.NaN)))
        assertEquals(-1.0, number("clamp(1, 2, 0)"))
        val broken =
            object : ConditionContext {
                override val random = SeededRandom(1)

                override fun value(
                    name: String,
                    args: List<Any>,
                ): Any = error("the host failed")
            }
        assertFalse(compiling.condition("sheltered")!!.test(broken))
        assertTrue(compiling.warnings.last().contains("the host failed"))
    }

    @Test
    fun `a config cannot write lines of its own into the log`() {
        val condition = compiling.condition("1 /\r\nlight > 0")!!
        assertFalse(condition.test(FakeContext(mapOf("light" to 0))))
        assertTrue(compiling.warnings.single().none { it.isISOControl() })
    }

    @Test
    @Tag("R-EXP-05")
    fun `one expression serves many threads`() {
        val expression = compiling.formula("need(hunger) * 2 + (mood = calm ? trust : -trust)")!!
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks =
                (0 until 8).map { thread ->
                    Callable {
                        (0 until 10_000).all { i ->
                            val value = thread * 10_000 + i
                            val mood = if (thread % 2 == 0) "calm" else "fear"
                            val context =
                                FakeContext(mapOf("need(hunger)" to value, "mood" to mood, "trust" to thread))
                            val sign = if (thread % 2 == 0) 1 else -1
                            expression.evaluateGame(context, -1.0) == value * 2.0 + sign * thread
                        }
                    }
                }
            assertTrue(pool.invokeAll(tasks).all { it.get() })
        } finally {
            pool.shutdown()
        }
        assertEquals(emptyList<Any>(), compiling.warnings)
    }
}
