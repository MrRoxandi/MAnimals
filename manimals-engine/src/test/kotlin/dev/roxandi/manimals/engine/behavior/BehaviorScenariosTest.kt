package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.testkit.GoldenFile
import dev.roxandi.manimals.testkit.SimWorld
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration

private val GRAZER =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            choose:
              every: 10t
              inertia: 0.15
              noise: 0
              options:
                - graze: need(hunger) * 1.2 ?need(hunger) > 0.5
                - rest: 0.3 + state_time / 100t ?need(energy) < 0.6
                - idle: 0.2
          graze:
            animation: graze
            on_tick{every=2t}:
              - need{type=hunger, add=-0.02}
            transitions:
              - when: need(hunger) < 0.1 -> idle
          rest:
            posture: lie
            enter_anim: lie_down
            exit_anim: stand_up
            history: shallow
            cooldown: 10m
            initial: chew
            states:
              chew:
                animation: chew
                on_tick{every=1t}:
                  - need{type=hunger, add=-0.01}
                after: 20s..40s -> doze
              doze:
                animation: lie_idle
                max_time: 3m
            transitions:
              - after: 2m..4m -> ^idle
    """.trimIndent()

private val HORSE =
    """
    regions:
      mood:
        initial: calm
        states:
          calm: {}
          fear: {}
          panic: {}
        transitions:
          - on: damaged -> fear
          - on: signal:panic -> panic
          - after: 10t -> calm
      activity:
        initial: rest
        states:
          rest:
            history: deep
            initial: chew
            states:
              chew:
                animation: chew
                after: 5t -> doze
              doze:
                animation: lie_idle
                after: 1000t -> chew
            interrupts:
              - on: damaged -> ^flee
              - when: mood in [fear, panic] -> ^flee
          flee:
            animation: run
            after: 8s -> ^rest
    """.trimIndent()

private val FEEDER =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            choose:
              every: 1000t
              noise: 0
              threshold: 0.3
              options:
                - approach: need(hunger) * bravery
                - rest: 0.1
          approach:
            animation: walk
            after: 1000t -> idle
          rest:
            animation: rest
            after: 1000t -> idle
    """.trimIndent()

private val FLIGHT =
    """
    vars:
      fear_level: { type: double, initial: 0.4 }
    regions:
      activity:
        initial: idle
        states:
          idle:
            transitions:
              - on: damaged -> flee
          flee:
            animation: run
            after: 100t -> ^idle
    """.trimIndent()

private val FLIGHT_WITHOUT_FLEE =
    """
    vars:
      fear_level: { type: double, initial: 0.4 }
    regions:
      activity:
        initial: idle
        states:
          idle: {}
    """.trimIndent()

class BehaviorScenariosTest {
    @Test
    @Tag("R-BHV-05")
    fun `S-01 a full cow stands, lies down to chew, dozes and stands up`() {
        val world = SimWorld(seed = 5)
        world.add("cow", runtimeBehavior(GRAZER), mapOf("need(hunger)" to 0.0, "need(energy)" to 0.3))
        world.ticks(6000)
        assertEquals("activity/idle", world.animal("cow").runtime.activePath("activity"), world.text())
        GoldenFile.assertMatches("scenario-s01.txt", world.text())
    }

    @Test
    @Tag("R-BHV-05")
    fun `S-02 a hit interrupts chewing, panic drives the flight and history brings the horse back`() {
        val world = SimWorld(seed = 7)
        world.add("horse", runtimeBehavior(HORSE), mapOf("night" to false))
        world.ticks(5)
        assertEquals("activity/rest/doze", world.animal("horse").runtime.activePath("activity"))
        world.tick(mapOf("horse" to listOf(BehaviorEvent("damaged"))))
        assertEquals("activity/flee", world.animal("horse").runtime.activePath("activity"))
        assertEquals("mood/fear", world.animal("horse").runtime.activePath("mood"))
        world.ticks(200)
        assertEquals("activity/rest/doze", world.animal("horse").runtime.activePath("activity"))
        assertEquals("mood/calm", world.animal("horse").runtime.activePath("mood"))
        GoldenFile.assertMatches("scenario-s02.txt", world.text())
    }

    @Test
    @Tag("R-BHV-12")
    fun `S-03 a cowardly cow stays away from the feeder and a brave one goes`() {
        val world = SimWorld(seed = 3)
        world.add(
            "cow",
            runtimeBehavior(FEEDER),
            mapOf("need(hunger)" to 0.8, "bravery" to 0.2),
        )
        world.add(
            "bull",
            runtimeBehavior(FEEDER),
            mapOf("need(hunger)" to 0.8, "bravery" to 0.8),
        )
        world.ticks(3)
        assertEquals("activity/idle", world.animal("cow").runtime.activePath("activity"))
        assertEquals("activity/approach", world.animal("bull").runtime.activePath("activity"))
        GoldenFile.assertMatches("scenario-s03.txt", world.text())
    }

    @Test
    @Tag("R-BHV-21")
    fun `S-07 a reload during flight keeps the path and removed state starts at initial`() {
        val world = SimWorld(seed = 1)
        world.add("horse", runtimeBehavior(FLIGHT), mapOf("need(hunger)" to 0.5))
        world.tick(mapOf("horse" to listOf(BehaviorEvent("damaged"))))
        assertEquals("activity/flee", world.animal("horse").runtime.activePath("activity"))
        world.animal("horse").runtime.setVar("fear_level", 0.9)

        world.rebind("horse", runtimeBehavior(FLIGHT))
        world.tick()
        assertEquals("activity/flee", world.animal("horse").runtime.activePath("activity"))
        assertEquals(0.9, world.animal("horse").runtime.varValue("fear_level"))

        world.rebind("horse", runtimeBehavior(FLIGHT_WITHOUT_FLEE))
        world.tick()
        assertEquals("activity/idle", world.animal("horse").runtime.activePath("activity"))
        assertTrue(world.warnings.any { "the state activity/flee is gone" in it }, world.warnings.toString())
        assertEquals(0.9, world.animal("horse").runtime.varValue("fear_level"))
    }

    @Test
    @Tag("R-BHV-17")
    fun `S-08 the compiler rejects an instant cycle and the runtime stops a live one`() {
        val test = BehaviorTest()
        val broken =
            """
            regions:
              activity:
                initial: a
                states:
                  a:
                    after: 0 -> b
                  b:
                    after: 0 -> a
            """.trimIndent()
        assertEquals(null, test.compileText("cycle", broken))
        assertTrue(test.codes().contains("MA-BHV-020"), test.codes().toString())

        val world = SimWorld(seed = 2)
        val looping =
            """
            regions:
              activity:
                initial: a
                states:
                  a:
                    choose:
                      noise: 0
                      options:
                        - b: 1
                  b:
                    choose:
                      noise: 0
                      options:
                        - a: 1
            """.trimIndent()
        world.add("horse", runtimeBehavior(looping))
        assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            world.tick()
            world.tick()
        }
        assertTrue(world.warnings.any { "stopped until the next tick" in it }, world.warnings.toString())
    }
}
