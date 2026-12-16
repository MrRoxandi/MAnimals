package dev.roxandi.manimals.modules.riding.domain

import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideReasons
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class RideRulesTest {
    private val ok = MountCheck(true, true, true, true, 60.0, 50.0, true, true)
    private val gaits = mapOf(WALK to 0.4, TROT to 0.7, GALLOP to 1.0)

    @Test
    @Tag("R-RIDE-03")
    fun `a rider is refused for the first reason that holds`() {
        assertNull(refusal(ok))
        assertEquals(RideReasons.NOT_RIDEABLE, refusal(ok.copy(rideable = false, grownUp = false)))
        assertEquals(RideReasons.TOO_YOUNG, refusal(ok.copy(grownUp = false, mayRide = false)))
        assertEquals(RideReasons.NOT_ALLOWED, refusal(ok.copy(mayRide = false, trust = 0.0)))
        assertEquals(RideReasons.NO_TRUST, refusal(ok.copy(trust = 49.9, saddled = false)))
        assertEquals(RideReasons.NO_SADDLE, refusal(ok.copy(saddled = false, seatFree = false)))
        assertEquals(RideReasons.FULL, refusal(ok.copy(seatFree = false)))
        assertNull(refusal(ok.copy(trust = 50.0)))
    }

    @Test
    @Tag("R-RIDE-03")
    fun `everything that is required has to be worn`() {
        assertTrue(saddled(emptySet(), emptyList()))
        assertTrue(saddled(setOf("saddle"), listOf("bow", "saddle")))
        assertFalse(saddled(setOf("saddle", "bridle"), listOf("saddle")))
    }

    @Test
    @Tag("R-RIDE-05")
    fun `the input picks the gait and a tired animal does not gallop`() {
        assertNull(gaitOf(RideInput.NONE, false))
        assertEquals(TROT, gaitOf(RideInput(forward = 1.0), false))
        assertEquals(GALLOP, gaitOf(RideInput(forward = 1.0, sprint = true), false))
        assertEquals(WALK, gaitOf(RideInput(forward = 1.0, sprint = true), true))
        assertEquals(WALK, gaitOf(RideInput(forward = 1.0), true))
        assertNull(gaitOf(RideInput.NONE, true))
        assertEquals(WALK, gaitOf(RideInput(forward = -1.0), false))
        assertEquals(WALK, gaitOf(RideInput(strafe = 1.0), false))
        assertNull(gaitOf(RideInput(sprint = true, jump = true), false))
    }

    @Test
    @Tag("R-RIDE-05")
    fun `the speed of a gait is its share of the top speed, backwards it is slower`() {
        assertEquals(0.28, targetSpeed(0.4, gaits, TROT, false), 1e-9)
        assertEquals(0.4, targetSpeed(0.4, gaits, GALLOP, false), 1e-9)
        assertEquals(-0.08, targetSpeed(0.4, gaits, WALK, true), 1e-9)
        assertEquals(0.0, targetSpeed(0.4, gaits, null, false), 1e-9)
        assertEquals(0.0, targetSpeed(0.4, gaits, "canter", false), 1e-9)
    }

    @Test
    @Tag("R-RIDE-05")
    fun `the speed goes to its target by steps`() {
        assertEquals(0.12, stepSpeed(0.1, 0.5, 0.02, 0.04), 1e-9)
        assertEquals(0.5, stepSpeed(0.49, 0.5, 0.02, 0.04), 1e-9)
        assertEquals(0.46, stepSpeed(0.5, 0.0, 0.02, 0.04), 1e-9)
        assertEquals(0.0, stepSpeed(0.03, 0.0, 0.02, 0.04), 1e-9)
        assertEquals(0.3, stepSpeed(0.3, 0.3, 0.02, 0.04), 1e-9)
    }

    @Test
    @Tag("R-RIDE-01")
    fun `a turn to the left lowers the yaw and the heading follows Minecraft`() {
        assertEquals(-6.0, stepYaw(0.0, 1.0, 6.0), 1e-9)
        assertEquals(6.0, stepYaw(0.0, -3.0, 6.0), 1e-9)
        assertEquals(0.0, stepYaw(360.0, 0.0, 6.0), 1e-9)
        val south = heading(0.0, 1.0)
        assertEquals(0.0, south.first, 1e-9)
        assertEquals(1.0, south.second, 1e-9)
        val west = heading(90.0, 1.0)
        assertEquals(-1.0, west.first, 1e-9)
        assertEquals(0.0, west.second, 1e-9)
    }

    @Test
    @Tag("R-RIDE-04")
    fun `a gallop spends stamina, rest gives it back and zero means exhausted until it recovers`() {
        val full = Stamina(10.0)
        assertEquals(Stamina(9.0), stepStamina(full, 10.0, GALLOP, 1.0, 0.3, 2.0, 0.3).copy(value = 9.0))
        assertEquals(Stamina(10.0), stepStamina(full, 10.0, null, 1.0, 0.3, 2.0, 0.3))
        assertEquals(Stamina(0.5), stepStamina(Stamina(0.2), 10.0, TROT, 1.0, 0.3, 2.0, 0.3).copy(value = 0.5))
        val spent = stepStamina(Stamina(1.0), 10.0, GALLOP, 1.0, 0.3, 2.0, 0.3)
        assertEquals(Stamina(0.0, true), spent)
        // Exhausted: a gallop no longer drains, and the animal stays tired until 30% is back.
        assertEquals(Stamina(0.3, true), stepStamina(spent, 10.0, TROT, 1.0, 0.3, 2.0, 0.3))
        assertEquals(Stamina(2.4, true), stepStamina(Stamina(1.8, true), 10.0, null, 1.0, 0.3, 2.0, 0.3))
        assertEquals(Stamina(3.0, false), stepStamina(Stamina(2.4, true), 10.0, null, 1.0, 0.3, 2.0, 0.3))
    }

    @Test
    @Tag("R-RIDE-05")
    fun `a jump grows with the gene and never goes below the base`() {
        assertEquals(0.2, jumpPower(0.0), 1e-9)
        assertEquals(0.2, jumpPower(-1.0), 1e-9)
        assertEquals(0.65, jumpPower(1.0), 1e-9)
    }
}
