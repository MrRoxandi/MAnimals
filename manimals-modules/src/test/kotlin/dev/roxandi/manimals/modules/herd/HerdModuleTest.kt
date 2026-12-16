package dev.roxandi.manimals.modules.herd

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.modules.shared.Pony
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

class HerdModuleTest {
    private val herd = HerdModule()

    private fun sheep(
        age: Long,
        bravery: Double,
        stage: String = "adult",
    ): Animal =
        object : Animal by Pony(UUID(0, age), stage) {
            override val livedTicks = age
            override val personality = mapOf("bravery" to bravery)
        }

    @Test
    @Tag("R-HERD-01")
    fun `bravery then age decide among adults`() {
        val lamb = sheep(1, 1.0, "baby")
        val ram = sheep(10, 0.8)
        assertNull(herd.leader(listOf(lamb)))
        assertEquals(ram, herd.leader(listOf(lamb, sheep(5, 0.8), ram, sheep(20, 0.7))))
    }

    @Test
    @Tag("R-HERD-03")
    fun `only males strictly above the threshold defend`() {
        val flock = (1L..20).map { sheep(it, 0.8) }
        assertTrue(flock.any { herd.defends(it, 0.7) })
        assertTrue(flock.any { !herd.defends(it, 0.7) })
        assertFalse(flock.any { herd.defends(it, 0.8) })
    }
}
