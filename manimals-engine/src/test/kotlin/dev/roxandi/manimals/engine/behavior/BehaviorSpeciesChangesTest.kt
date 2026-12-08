package dev.roxandi.manimals.engine.behavior

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val BASE =
    """
    regions:
      activity:
        states:
          idle:
            choose:
              options:
                - graze: 0.5
          graze: { after: 1s -> idle }
        transitions:
          - after: 1m -> idle
    """.trimIndent()

private val PARAMETRIZED =
    """
    params: { anim: slow }
    regions:
      activity:
        states:
          idle: { animation: "${'$'}{anim}", after: 1s -> idle }
    """.trimIndent()

class BehaviorSpeciesChangesTest {
    private fun test(vararg files: Pair<String, String>) = BehaviorTest(additions = mapOf(*files))

    private fun CompiledBehavior?.targets(path: String) = checkNotNull(this?.state(path)).transitions.map { it.target }

    @Test
    @Tag("R-BHV-03")
    fun `override of a misspelled state is an error, not a new state`() {
        val test = test("base" to BASE)
        assertNull(test.compileText("probe", "extends: [base]\noverride: { activity.gaze: { animation: eat } }"))
        assertEquals(listOf("MA-CFG-021"), test.codes())
    }

    @Test
    @Tag("R-BHV-03")
    fun `override of a misspelled choose option is an error`() {
        val test = test("base" to BASE)
        assertNull(test.compileText("probe", "extends: [base]\noverride: { activity.idle.choose.options.gaze: 1 }"))
        assertEquals(listOf("MA-CFG-021"), test.codes())
    }

    @Test
    @Tag("R-BHV-18")
    fun `a transition into a nested state makes its parents reachable`() {
        val test = test()
        test.compileText(
            "probe",
            """
            regions:
              activity:
                states:
                  idle: { after: 1s -> panic/run }
                  panic:
                    states:
                      run: { after: 1s -> ^idle }
            """.trimIndent(),
        )
        assertEquals(emptyList<String>(), test.codes())
    }

    @Test
    @Tag("R-CFG-06")
    fun `a parameter of the species beats the default of a behavior template`() {
        val test = test("base" to PARAMETRIZED)
        val params = behaviorYaml("anim: fast", "species/probe.yml").entries.mapValues { it.value.value }
        val behavior = test.compile("probe", behaviorYaml("extends: [base]", "species/probe.yml"), params)
        assertEquals("fast", behavior?.state("activity/idle")?.animation)
    }

    @Test
    @Tag("R-CFG-06")
    fun `a parameter of the behavior section beats the one of the species`() {
        val test = test("base" to PARAMETRIZED)
        val params = behaviorYaml("anim: fast", "species/probe.yml").entries.mapValues { it.value.value }
        val section = behaviorYaml("extends: [base]\nparams: { anim: own }", "species/probe.yml")
        assertEquals("own", test.compile("probe", section, params)?.state("activity/idle")?.animation)
        assertEquals(emptyList<String>(), test.codes())
    }

    @Test
    @Tag("R-CFG-07")
    fun `transitions with and without plus in one map both stay`() {
        val behavior =
            test().compileText(
                "probe",
                """
                regions:
                  activity:
                    states:
                      a:
                        transitions: ["after: 1s -> b"]
                        transitions+: ["after: 2s -> c"]
                      b: { after: 1s -> a }
                      c: { after: 1s -> a }
                """.trimIndent(),
            )
        assertEquals(listOf("activity/b", "activity/c"), behavior.targets("activity/a"))
    }

    @Test
    @Tag("R-CFG-07")
    fun `tilde removes the inherited transitions`() {
        val test = test("base" to BASE)
        val behavior = test.compileText("probe", "extends: [base]\nregions: { activity: { transitions: ~ } }")
        assertEquals(
            0,
            behavior
                ?.regions
                ?.single()
                ?.transitions
                ?.size,
        )
    }
}
