package dev.roxandi.manimals.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class PopulationsTest {
    @Test
    fun `inspection and admission carry stable IDs counts and reasons without a live body`() {
        val view =
            PopulationView(
                "market",
                "city",
                "birds:pigeon",
                12,
                18,
                8,
                2,
                1,
                21,
                80,
                14,
                40,
                2,
                500,
                1400,
                PopulationReason.COOLDOWN,
            )
        assertEquals(listOf("market", "city", "birds:pigeon"), listOf(view.area, view.world, view.species))
        assertEquals(1, view.target - view.active - view.dormant - view.reserved)
        assertEquals(18, view.maximum)
        assertEquals(59, view.worldMaximum - view.worldOccupied)
        assertEquals(26, view.worldModelMaximum - view.worldModels)
        assertEquals(2, view.observers)
        assertEquals(900, view.nextAttempt - view.evaluatedAt)
        assertNull(PopulationResult(view.reason).id)
        val id = UUID(1, 2)
        val success = PopulationResult(PopulationReason.SPAWNED, id)
        assertEquals(id, success.id)
        assertEquals(PopulationReason.SPAWNED, success.reason)
        val roost = PopulationAnchor(view.world, "roof", 3, 73, -4)
        assertEquals("city/roof", "${roost.world}/${roost.name}")
        assertEquals(listOf(3, 73, -4), listOf(roost.x, roost.y, roost.z))
        val metrics = PopulationMetrics(10, 2, 4, 1, true, 30, 50, 3)
        assertEquals(8, metrics.admitted - metrics.retired)
        assertTrue(metrics.degraded)
        assertEquals(80, metrics.lastNanos + metrics.simulationNanos)
        assertEquals(4, metrics.skipped)
        assertEquals(4, metrics.pending + metrics.backlog)
    }
}
