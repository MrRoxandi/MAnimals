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
    fun `a tracked event that lost to an animation wait cannot replay later`() {
        val event = BehaviorEvent("damaged")
        val receipt = EventReceipt(event)
        test.runtime.tick(listOf(BehaviorEvent("petted"), event), receipt = receipt)
        assertEquals(false, receipt.handled)
        assertEquals(false, test.runtime.handles(event))
        test.ticks(3)
        assertEquals("activity/idle", test.path())
        assertEquals(true, test.runtime.handles(event))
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
    fun `a snapshot of a waiting region finishes the transition after a restart`() {
        test.tick(BehaviorEvent("petted"))
        val snapshot = test.runtime.snapshot()
        assertEquals(
            "activity/idle",
            snapshot.regions
                .getValue("activity")
                .single()
                .path,
        )

        val restored = RuntimeHarness(REST, snapshot = snapshot)
        val first = restored.tick()

        // `on_exit` ran before the restart; `do:` and `on_enter` run now.
        assertEquals(listOf("done", "entered"), sound(first))
        assertEquals("activity/idle", restored.path())
        restored.ticks(5)
        assertEquals("activity/flee", restored.path())
    }

    @Test
    fun `a new graph keeps the pending entry`() {
        test.tick(BehaviorEvent("petted"))

        test.runtime.rebind(runtimeBehavior(REST))
        val first = test.tick()

        assertEquals(listOf("done", "entered"), sound(first))
        assertEquals("activity/idle", test.path())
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
