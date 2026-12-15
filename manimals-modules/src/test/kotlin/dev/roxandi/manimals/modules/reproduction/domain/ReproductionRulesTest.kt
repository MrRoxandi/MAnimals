package dev.roxandi.manimals.modules.reproduction.domain

import dev.roxandi.manimals.engine.random.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ReproductionRulesTest {
    @Test
    @Tag("R-LIFE-06")
    fun `each failed condition stops conception independently`() {
        val female =
            Mate(female = true, adult = true, hunger = 61.0, available = true, sterile = false, inSeason = true)
        val male = female.copy(female = false)
        assertTrue(canConceive(female, male, 60.0, permitted = true))
        val unavailable =
            listOf(
                male.copy(female = true),
                male.copy(adult = false),
                male.copy(hunger = 60.0),
                male.copy(available = false),
                male.copy(sterile = true),
                male.copy(inSeason = false),
            )
        for (mate in unavailable) assertFalse(canConceive(female, mate, 60.0, permitted = true))
        assertFalse(canConceive(female, male, 60.0, permitted = false))
    }

    @Test
    @Tag("R-LIFE-08")
    fun `the cold pauses incubation until it reaches the limit and heat resets exposure`() {
        val egg = Incubation()
        val warmed = egg.advance(3, warm = true, duration = 10, coldLimit = 5)
        assertEquals(Incubation(progress = 3), warmed)
        val chilled = warmed.advance(4, warm = false, duration = 10, coldLimit = 5)
        assertEquals(Incubation(progress = 3, cold = 4), chilled)
        assertTrue(chilled.advance(1, warm = false, duration = 10, coldLimit = 5).spoiled(5))
        val hatched = chilled.advance(7, warm = true, duration = 10, coldLimit = 5)
        assertEquals(Incubation(progress = 10), hatched)
        assertTrue(hatched.ready(10))
    }

    @Test
    @Tag("R-GEN-03")
    fun `inbreeding may lower fertility but never creates a negative chance`() {
        assertEquals(0.75, fertility(1.0, 0.25, 1.0))
        assertEquals(0.0, fertility(0.8, 0.25, 5.0))
        assertTrue(SeededRandom(5).nextDouble() < fertility(1.0, 0.0, 1.0))
    }
}
