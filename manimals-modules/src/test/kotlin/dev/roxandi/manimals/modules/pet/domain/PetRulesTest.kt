package dev.roxandi.manimals.modules.pet.domain

import dev.roxandi.manimals.api.PetCommands
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-TAME-06")
class PetRulesTest {
    private val rules = PetRules()

    @Test
    fun `commands open with the trust in the order of the list`() {
        assertEquals(emptySet<String>(), available(rules, 19.9))
        assertEquals(setOf("follow", "stay", "sit"), available(rules, 20.0))
        assertEquals(setOf("follow", "stay", "sit"), available(rules, 49.9))
        assertEquals(PetCommands.ALL.toSet(), available(rules, 50.0))
        assertEquals(PetCommands.ALL, available(rules, 100.0).toList())
    }

    @Test
    fun `an unknown command is never allowed`() {
        assertFalse(allowed(rules, "fly", 100.0))
        assertTrue(allowed(rules, "guard", 50.0))
        assertFalse(allowed(rules, "guard", 49.0))
        assertFalse(allowed(PetRules(mapOf("guard" to 90.0)), "follow", 100.0))
    }
}
