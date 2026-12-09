package dev.roxandi.manimals.modules.needs.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class DefaultDecayTest {
    @Test
    @Tag("R-NEED-01")
    fun `every standard need has a default speed in points per tick`() {
        val table =
            mapOf(
                NeedIds.HUNGER to 4.0,
                NeedIds.THIRST to 6.0,
                NeedIds.ENERGY to 3.0,
                NeedIds.SOCIAL to 2.0,
                NeedIds.COMFORT to 2.0,
            )
        table.forEach { (need, perHour) ->
            assertEquals(perHour / 72_000.0, checkNotNull(DefaultDecay.perTick(need)), 1e-12)
        }
        assertNull(DefaultDecay.perTick("hunger_of_an_addon"))
    }

    @Test
    @Tag("R-NEED-01")
    fun `the standard needs are listed once`() {
        assertEquals(listOf("hunger", "thirst", "energy", "social", "comfort"), NeedIds.ALL)
    }
}
