package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val WATCHFUL =
    horse(
        """
        regions:
          activity:
            initial: idle
            states:
              idle:
                transitions:
                  - when: emotion('fear') >= 0.5 -> flee
                  - on: damaged -> alarmed
              flee: {}
              alarmed: {}
        """,
    )

class BehaviorConditionsTest {
    private var rig: BehaviorRig? = null

    // A full-detail animal that decides every tick, so only the cadence of the conditions can hold a `when` back.
    private fun rig(): BehaviorRig =
        BehaviorRig(mutableMapOf("species/horse.yml" to WATCHFUL), "behavior: { period: 1t }").also {
            rig = it
            val report = it.load()
            assertFalse(report.failed, report.diagnostics.toString())
        }

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    @Test
    @Tag("R-SIM-01")
    fun `a full-detail animal looks at its conditions once in five ticks`() {
        val rig = rig()
        val body = rig.spawn("horse")
        rig.run(1)
        // The first decision looked at the conditions; the fear comes after it.
        rig.behaviors.brain(body)?.let { brain -> brain.addEmotion("fear", 0.9, rig.clock.tick) }

        rig.run(4)
        assertEquals("activity/idle", rig.state(body))

        rig.run(1)
        assertEquals("activity/flee", rig.state(body))
    }

    @Test
    @Tag("R-SIM-01")
    fun `an event still reaches a full-detail animal between two looks at the conditions`() {
        val rig = rig()
        val body = rig.spawn("horse")
        rig.run(1)
        rig.run(1)

        rig.behaviors.raise(body, BehaviorEvent("damaged", mapOf("by" to "player")))
        rig.run(1)

        assertEquals("activity/alarmed", rig.state(body))
    }
}
