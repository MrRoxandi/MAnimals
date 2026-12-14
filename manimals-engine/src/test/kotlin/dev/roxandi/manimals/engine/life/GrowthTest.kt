package dev.roxandi.manimals.engine.life

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

// A species that skips `juvenile`, like the chicken of the example content.
private val CHICKEN =
    Growth(
        listOf(
            Stage("egg", duration = 1_000),
            Stage("baby", duration = 2_000, scale = 0.6),
            Stage("adult", duration = 4_000, scale = 1.0),
            Stage("old", scale = 0.95),
        ),
    )

class GrowthTest {
    @Test
    @Tag("R-LIFE-01")
    fun `a spawned animal starts as an adult and a species without one as its first stage`() {
        assertEquals("adult", CHICKEN.age(null).stage)
        assertEquals(Stage("adult", 4_000, 1.0), CHICKEN.startStage)

        val young = Growth(listOf(Stage("baby", 100, 0.5), Stage("adult", 200, 1.0)))
        assertEquals("adult", young.age(null).stage)
        assertEquals("baby", young.age("baby").stage)
        val noAdult = Growth(listOf(Stage("egg", 100), Stage("baby", 200)))
        assertEquals("egg", noAdult.age(null).stage)
        assertEquals("baby", noAdult.age("baby").stage)
        // A stage the species lost falls back to the start stage instead of freezing the animal.
        assertEquals("adult", CHICKEN.age("juvenile").stage)
    }

    @Test
    @Tag("R-LIFE-01")
    fun `a species has at least one stage`() {
        assertThrows<IllegalArgumentException> { Growth(emptyList()) }
    }

    @Test
    @Tag("R-LIFE-01")
    fun `an animal moves to the next stage when the duration passes`() {
        assertEquals(Grown(StageAge("baby", 1_999), false), CHICKEN.advance(StageAge("baby", 1_000), 999))
        assertEquals(Grown(StageAge("adult", 0), true), CHICKEN.advance(StageAge("baby", 1_000), 1_000))
        // A species that skips a stage goes on to the one after it.
        assertEquals(Grown(StageAge("adult", 10), true), CHICKEN.advance(StageAge("baby", 1_990), 20))
    }

    @Test
    @Tag("R-LIFE-01")
    fun `a catch-up carries the ticks past every stage it covers`() {
        // A gap of one baby stage and a part of the adult one.
        val grown = CHICKEN.advance(StageAge("baby", 1_500), 3_000)
        assertEquals(StageAge("adult", 2_500), grown.age)
        assertTrue(grown.changed)

        // The last stage has no end: the age inside it keeps counting.
        assertEquals(StageAge("old", 7_000), CHICKEN.advance(StageAge("adult", 3_000), 8_000).age)
        // A stage that does end never holds more ticks than its duration.
        val short = Growth(listOf(Stage("baby", 100), Stage("adult", 100)))
        assertEquals(StageAge("adult", 100), short.advance(StageAge("adult", 90), 50).age)
    }

    @Test
    @Tag("R-LIFE-01")
    fun `ticks that are not positive do not age an animal`() {
        val age = StageAge("baby", 10)
        assertEquals(Grown(age, false), CHICKEN.advance(age, 0))
        assertEquals(Grown(age, false), CHICKEN.advance(age, -50))
    }

    @Test
    @Tag("R-LIFE-02")
    fun `the scale of the model grows smoothly through a stage`() {
        assertEquals(0.6, CHICKEN.scale(StageAge("baby", 0)))
        assertEquals(0.8, CHICKEN.scale(StageAge("baby", 1_000)), 1e-9)
        assertEquals(1.0, CHICKEN.scale(StageAge("baby", 2_000)))
        // The old stage has no next one, so it stays at its own scale.
        assertEquals(0.95, CHICKEN.scale(StageAge("old", 500)))
        // A stage that has no duration keeps its scale.
        val still = Growth(listOf(Stage("adult", null, 1.0), Stage("old", null, 0.5)))
        assertEquals(1.0, still.scale(StageAge("adult", 9_000)))
    }

    @Test
    @Tag("R-LIFE-03")
    fun `a delicacy shortens the growth of a young animal, but a day has a limit`() {
        val bonus = FeedBonus(perMouthful = 600, perDay = 1_000)
        assertEquals(600, bonus.grant(day = 3, storedDay = null, given = 0))
        assertEquals(400, bonus.grant(day = 3, storedDay = 3, given = 600))
        assertEquals(0, bonus.grant(day = 3, storedDay = 3, given = 1_000))
        // The next day starts its own allowance.
        assertEquals(600, bonus.grant(day = 4, storedDay = 3, given = 1_000))
        assertEquals(600, bonus.grant(day = 4, storedDay = null, given = 0))
    }

    @Test
    @Tag("R-LIFE-03")
    fun `a species that allows no bonus gives none`() {
        assertEquals(0, FeedBonus(perMouthful = 600, perDay = 0).grant(day = 1, storedDay = null, given = 0))
        assertEquals(0, FeedBonus(perMouthful = 0, perDay = 1_000).grant(day = 1, storedDay = null, given = 0))
    }

    @Test
    @Tag("R-LIFE-03")
    fun `only an animal that has not grown up grows faster`() {
        assertTrue(CHICKEN.young(StageAge("egg")))
        assertTrue(CHICKEN.young(StageAge("baby")))
        assertFalse(CHICKEN.young(StageAge("adult", 10)))
        assertFalse(CHICKEN.young(StageAge("old")))
        // A species without an adult stage counts every stage but the last one as young.
        val noAdult = Growth(listOf(Stage("baby", 100), Stage("juvenile", 100)))
        assertTrue(noAdult.young(StageAge("baby")))
        assertFalse(noAdult.young(StageAge("juvenile")))
    }

    @Test
    @Tag("R-LIFE-04")
    fun `only an adult rides unless its stage allows it`() {
        assertTrue(canRide("adult", null))
        assertFalse(canRide("baby", null))
        assertFalse(canRide("old", null))
        assertFalse(canRide(null, null))
        // A species may carry a rider earlier: the stage says so in its own file.
        assertTrue(canRide("juvenile", true))
        assertFalse(canRide("adult", false))
    }

    @Test
    @Tag("R-LIFE-04")
    fun `an old animal works less, moves less and breeds less`() {
        assertEquals(0.5, atOldStage("old", 0.5))
        assertEquals(1.0, atOldStage("adult", 0.5))
        assertEquals(1.0, atOldStage(null, 0.5))
    }

    @Test
    @Tag("R-LIFE-01")
    fun `a start stage and a lost stage fall back to the first one`() {
        val growth = Growth(listOf(Stage("egg", 100, 0.5), Stage("adult", null, 1.0)), start = "missing")
        assertEquals("adult", growth.startStage.name)
        assertEquals(StageAge("adult", 0), growth.advance(StageAge("nope", 0), 0).age)
        assertEquals(1.0, growth.scale(StageAge("nope", 0)))
        assertFalse(growth.young(StageAge("nope", 0)))
        val noAdult = Growth(listOf(Stage("egg", 100, 0.5), Stage("baby", null, 1.0)), start = "missing")
        assertEquals("egg", noAdult.startStage.name)
        val named = Growth(listOf(Stage("egg", 100), Stage("adult", null)), start = "adult")
        assertEquals("adult", named.startStage.name)
        val zero = Growth(listOf(Stage("a", 0, 0.4), Stage("b", null, 1.0)))
        assertEquals(0.4, zero.scale(StageAge("a", 1)))
    }
}
