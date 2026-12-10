package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.NamespacedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val CHICKEN = NamespacedId.of("chicken")

private fun files() =
    mutableMapOf(
        "behaviors/base.yml" to
            """
            id: base
            abstract: true
            regions:
              activity:
                initial: idle
                states:
                  idle: {}
            """.trimIndent(),
        "behaviors/young.yml" to
            """
            id: young
            abstract: true
            regions:
              activity:
                initial: play
                states:
                  play: {}
            """.trimIndent(),
        "species/chicken.yml" to
            """
            body: { type: CHICKEN, movement: ground }
            model: { stages: { baby: { duration: 1d }, adult: {} } }
            behavior: { extends: [base] }
            stages: { baby: { behavior: { add_templates: [young] } } }
            """.trimIndent(),
    )

class StageBehaviorTest {
    @Test
    @Tag("R-BHV-03")
    fun `a stage compiles the behavior of the species with its own templates`() {
        BehaviorRig(files()).use { rig ->
            val report = rig.load()
            assertTrue(!report.failed, report.diagnostics.toString())

            val species = rig.behavior("chicken")
            assertTrue("activity/play" !in species.states, species.states.keys.toString())
            val baby = checkNotNull(checkNotNull(report.snapshot).stageBehaviors[CHICKEN]?.get("baby"))
            assertTrue("activity/play" in baby.states, baby.states.keys.toString())
            // A stage without templates has no graph of its own.
            assertNull(report.snapshot.stageBehaviors[CHICKEN]?.get("adult"))
        }
    }

    @Test
    @Tag("R-BHV-03")
    fun `an animal runs the graph of its stage and takes the next one when it grows up`() {
        BehaviorRig(files()).use { rig ->
            rig.load()
            val body = rig.spawn("chicken")
            rig.run()
            assertEquals("activity/idle", rig.state(body))

            rig.binder.update(checkNotNull(rig.binder.get(body))) { it.copy(stage = "baby") }
            rig.binder.refresh()
            rig.run()
            assertEquals("activity/play", rig.state(body))
        }
    }
}
