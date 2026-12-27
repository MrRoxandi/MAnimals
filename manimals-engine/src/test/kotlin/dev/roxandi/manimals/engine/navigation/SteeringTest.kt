package dev.roxandi.manimals.engine.navigation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("MA-S08")
class SteeringTest {
    private val start = Waypoint(0, 0.0, 0)

    @Test
    fun `ground follows the surface across slabs stairs and a one block drop`() {
        val heights = listOf(0.0, 0.5, 1.5, 0.5, 0.0)
        val steps =
            route(start, start.copy(x = 4), true, 48) { _, step ->
                heights.getOrNull(step.x)?.takeIf { step.z == 0 }?.let { step.copy(y = it) }
            }
        assertEquals(heights.drop(1), steps.map { it.y })
        assertTrue(route(start, start.copy(x = 2), true, 48) { _, step -> step.copy(y = 1.5) }.isEmpty())
    }

    @Test
    fun `a flier crosses above a wall and descends onto the roof`() {
        val roof = Waypoint(4, 2.0, 0)
        val steps =
            route(start, roof, false, 48) { _, step ->
                step.takeIf { it.z == 0 && (it.x != 2 || it.y >= 3) }
            }
        assertEquals(roof, steps.last())
        assertTrue(Waypoint(2, 3.0, 0) in steps)
        assertTrue(route(start, roof, false, 48) { _, _ -> null }.isEmpty())
        assertTrue(route(start, start, false, 48) { _, _ -> error("already there") }.isEmpty())
    }

    @Test
    fun `a distant target yields a bounded partial route`() {
        var probes = 0
        val steps =
            route(start, start.copy(x = 5000), false, 8) { _, step ->
                probes++
                step
            }
        assertTrue(probes <= 48)
        assertEquals(7, steps.last().x)
    }
}
