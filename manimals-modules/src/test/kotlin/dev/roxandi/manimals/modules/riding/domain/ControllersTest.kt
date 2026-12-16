package dev.roxandi.manimals.modules.riding.domain

import dev.roxandi.manimals.api.RideContext
import dev.roxandi.manimals.api.RideInput
import dev.roxandi.manimals.api.RideState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ControllersTest {
    @Test
    @Tag("R-RIDE-08")
    fun `jump runway glide dive ceiling and forced landing`() {
        val air = context().copy(clearance = 10.0)
        val run = RideInput(forward = 1.0, sprint = true)
        val fly = SpatialController.FLYING
        val moving = RideState(speed = air.top)
        val ground = air.copy(grounded = true)
        assertEquals(0.0, fly.step(RideState(), run, ground).vertical)
        assertEquals(air.top, fly.step(moving, run, ground).vertical)
        val jump = fly.step(RideState(), run.copy(jump = true, strafe = 1.0), ground)
        assertEquals(air.top, jump.vertical)
        assertEquals(-air.turnRate, jump.yaw)
        assertEquals(air.accel, jump.speed)
        val glide = fly.step(moving, RideInput.NONE, air)
        assertEquals(-air.brake, glide.vertical)
        assertEquals(air.top, glide.speed)
        assertEquals(0.0, fly.step(moving, run.copy(jump = true), air.copy(clearance = 0.0)).vertical)
        assertEquals(-air.top, fly.step(moving, run, air.copy(pitch = 90.0)).vertical)
        assertEquals(-air.brake, fly.step(moving, run.copy(jump = true), air.copy(landing = true)).vertical)
        val limited = air.copy(pitch = 90.0, flight = air.flight.copy(glide = false, dive = false))
        assertEquals(-air.brake, fly.step(moving, run, limited).vertical)
        assertEquals(0.0, SpatialController.HOVER.step(moving, RideInput.NONE, air).vertical)
        assertEquals(-air.top, SpatialController.SWIMMING.step(moving, run, limited).vertical)
        assertEquals(air.top, SpatialController.SWIMMING.step(moving, run.copy(jump = true), limited).vertical)
    }

    private val gaits = mapOf(WALK to 0.4, TROT to 0.7, GALLOP to 1.0)

    private fun context(
        gait: String? = TROT,
        load: Double = 0.0,
        draft: Double = 1.0,
        aim: Double? = null,
    ) = RideContext(
        top = 0.5,
        gaits = gaits,
        gait = gait,
        backwards = false,
        accel = 0.1,
        brake = 0.2,
        turnRate = 10.0,
        load = load,
        draft = draft,
        aim = aim,
    )

    @Test
    @Tag("R-RIDE-01")
    fun `the ground controller speeds up to its gait and turns with the keys`() {
        val next = GroundController.step(RideState(0.0, 0.0), RideInput(forward = 1.0, strafe = 1.0), context())
        assertEquals(RideState(0.1, -10.0), next)
        assertEquals(0.35, GroundController.step(RideState(0.34, 0.0), RideInput(forward = 1.0), context()).speed, 1e-9)
        assertEquals(0.0, GroundController.step(RideState(0.1, 0.0), RideInput.NONE, context(null)).speed, 1e-9)
    }

    @Test
    @Tag("R-RIDE-11")
    fun `a load slows a harness down by the draft gene and widens its curves`() {
        assertEquals(1.0, pull(0.0, 1.0), 1e-9)
        assertEquals(0.5, pull(1.0, 1.0), 1e-9)
        assertEquals(0.75, pull(1.0, 3.0), 1e-9)
        assertEquals(0.0, pull(5.0, 0.0), 1e-6)
        val light = HarnessController.step(RideState(0.3, 0.0), RideInput(forward = 1.0, strafe = 1.0), context())
        assertEquals(RideState(0.35, -4.0), light)
        val heavy = HarnessController.step(RideState(0.0, 0.0), RideInput(forward = 1.0), context(load = 1.0))
        assertEquals(0.05, heavy.speed, 1e-9)
        val stuck = HarnessController.step(RideState(0.3, 0.0), RideInput(forward = 1.0), context(load = 9.0))
        assertEquals(0.1, stuck.speed, 1e-9)
    }

    @Test
    @Tag("R-RIDE-02")
    fun `a leash turns to the holder by the shorter way and walks only with a gait`() {
        assertEquals(10.0, turnToward(0.0, 90.0, 10.0), 1e-9)
        assertEquals(-10.0, turnToward(0.0, -90.0, 10.0), 1e-9)
        assertEquals(-170.0, turnToward(-160.0, -170.0, 20.0), 1e-9)
        assertEquals(-175.0, turnToward(175.0, -170.0, 10.0).let { if (it > 180) it - 360 else it }, 1e-9)
        assertEquals(5.0, turnToward(0.0, 5.0, 10.0), 1e-9)
        val walking = LeashController.step(RideState(0.0, 0.0), RideInput.NONE, context(WALK, aim = 90.0))
        assertEquals(RideState(0.1, 10.0), walking)
        val still = LeashController.step(RideState(0.1, 20.0), RideInput.NONE, context(null))
        assertEquals(RideState(0.0, 20.0), still)
    }

    @Test
    @Tag("R-RIDE-02")
    fun `the first step of the chain that names a controller wins`() {
        assertEquals("a", resolve("a", "b", "c", "d", "e", GROUND))
        assertEquals("b", resolve(null, "b", "c", "d", "e", GROUND))
        assertEquals("c", resolve(null, " ", "c", "d", "e", GROUND))
        assertEquals("d", resolve(null, null, null, "d", "e", GROUND))
        assertEquals("e", resolve(null, null, null, null, "e", GROUND))
        assertEquals(GROUND, resolve(null, null, null, null, null, GROUND))
    }
}
