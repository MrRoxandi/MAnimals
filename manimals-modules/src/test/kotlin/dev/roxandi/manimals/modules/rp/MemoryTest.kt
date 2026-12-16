package dev.roxandi.manimals.modules.rp

import dev.roxandi.manimals.modules.rp.domain.Memories
import dev.roxandi.manimals.modules.rp.domain.scar
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

class MemoryTest {
    private val a = UUID(1, 0)
    private val b = UUID(2, 0)
    private val c = UUID(3, 0)

    @Test
    @Tag("R-RP-01")
    fun `strong dislikes survive eviction and attitudes saturate`() {
        val memory = Memories()
        memory.change(a, -2.0, 2)
        memory.change(b, 0.1, 2)
        memory.change(c, 2.0, 2)
        assertEquals(mapOf(a to -1.0, c to 1.0), memory.scores)
        memory.change(a, 0.5, 1)
        assertEquals(mapOf(c to 1.0), memory.scores)
    }

    @Test
    @Tag("R-RP-02")
    fun `cooldowns survive eviction and are local to the pair`() {
        val memory = Memories()
        assertTrue(memory.reserve(a, 0, 10))
        assertTrue(memory.reserve(b, 0, 10))
        assertFalse(memory.reserve(a, 9, 10))
        assertTrue(Memories().reserve(a, 9, 10))
        assertTrue(memory.reserve(a, 10, 10))
    }

    @Test
    @Tag("R-RP-08")
    fun `damage threshold is inclusive and chance is exclusive`() {
        assertFalse(scar(4.9, 5.0, 1.0, 0.0))
        assertFalse(scar(5.0, 5.0, 0.5, 0.5))
        assertTrue(scar(5.0, 5.0, 0.5, 0.49))
    }
}
