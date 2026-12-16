package dev.roxandi.manimals.modules.rp.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-RP-07")
class WorkRulesTest {
    @Test
    fun `only the relevant craft improves a gesture and bonuses never stack`() {
        val rates = Profession.entries.associateWith { 1.5 } + (Profession.SADDLER to 2.0)
        assertEquals(1.0, bonus("brush", rates) { false })
        assertEquals(1.0, bonus("brush", rates) { it == "manimals.profession.trainer" })
        assertEquals(1.5, bonus("brush", rates) { it == "manimals.profession.groom" })
        assertEquals(2.0, bonus("harness", rates) { true })
        assertEquals(1.0, bonus("unknown", rates) { true })
    }

    @Test
    fun `a caravan ends at the last linked animal and rejects cycles and forks`() {
        assertEquals("player", tail("player", emptyMap()))
        assertEquals("b", tail("player", mapOf("b" to "a", "a" to "player", "c" to "other")))
        assertEquals(null, tail("player", mapOf("a" to "player", "b" to "player")))
        assertEquals(null, tail("a", mapOf("b" to "a", "a" to "b")))
    }
}
