package dev.roxandi.manimals.engine.behavior

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val REST =
    """
    regions:
      activity:
        initial: rest
        states:
          rest:
            exit_anim: stand_up
            on_exit:
              - sound{s=leaving}
            on_tick{every=1t}:
              - sound{s=resting}
            transitions:
              - on: petted -> idle
                do:
                  - sound{s=done}
          idle:
            animation: idle
            enter_anim: shake
            on_enter:
              - sound{s=entered}
            after: 5t -> flee
            transitions:
              - on: damaged -> flee
          flee: {}
    """.trimIndent()

@Tag("R-BHV-05")
class BehaviorRuntimeWaitTest {
    private val test = RuntimeHarness(REST, waits = mapOf("stand_up" to 3L))

    @Test
    fun `a transition waits for the exit animation before do and on_enter`() {
        val first = test.tick(BehaviorEvent("petted"))
        assertEquals(listOf("leaving"), sound(first))
        assertEquals(listOf(Intent.Animation("stand_up", once = true)), first.filterIsInstance<Intent.Animation>())
        assertEquals("activity/rest", test.path())

        assertEquals(emptyList<Intent>(), test.ticks(2))
        assertEquals("activity/rest", test.path())

        val last = test.tick()
        assertEquals(listOf("done", "entered"), sound(last))
        assertEquals(listOf("shake", "idle"), animations(last))
        assertEquals("activity/idle", test.path())
    }

    @Test
    fun `events of the wait are delivered after it`() {
        test.tick(BehaviorEvent("petted"))
        test.tick(BehaviorEvent("damaged"))
        test.ticks(2)

        assertEquals("activity/flee", test.path())
    }

    @Test
    fun `an event that came with the one of the transition is kept too`() {
        test.tick(BehaviorEvent("petted"), BehaviorEvent("damaged"))
        test.ticks(3)

        assertEquals("activity/flee", test.path())
    }

    @Test
    fun `a snapshot of a waiting region is of the state it has not left`() {
        test.tick(BehaviorEvent("petted"))

        assertEquals(
            "activity/rest",
            test.runtime
                .snapshot()
                .regions
                .getValue("activity")
                .single()
                .path,
        )
    }

    @Test
    fun `the timers of the new state start when it is entered`() {
        test.tick(BehaviorEvent("petted"))
        test.ticks(7)
        assertEquals("activity/idle", test.path())

        test.tick()
        assertEquals("activity/flee", test.path())
    }

    @Test
    fun `without a length the transition happens at once`() {
        val instant = RuntimeHarness(REST)
        instant.tick(BehaviorEvent("petted"))

        assertEquals("activity/idle", instant.path())
    }
}
