package dev.roxandi.manimals.core.behavior

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val FOLLOWING =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            choose:
              noise: 0
              options:
                - follow: 0.4 ?near(#herd, 16)
                - wander: 0.2
          follow:
            animation: walk
            after: 5s -> idle
          wander:
            animation: walk
            after: 5s -> idle
    """

/** A lone animal has no herd near it: `near(#herd, 16)` must not pass for itself. */
class NearHerdTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    @Test
    fun `a lone cow does not follow a herd that is not there`() {
        val it = BehaviorRig(mutableMapOf("species/cow.yml" to horse(FOLLOWING))).also { rig = it }
        val report = it.load()
        assertTrue(!report.failed, report.diagnostics.toString())
        val body = it.spawn("cow", 0.5, 0.5)
        it.run(3)
        val scores = checkNotNull(it.behaviors.brain(body)).chooseScores()
        assertFalse("activity/follow" in scores, scores.toString())
        assertTrue("activity/wander" in scores, scores.toString())
    }
}
