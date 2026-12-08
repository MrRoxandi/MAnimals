package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.Severity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class BehaviorDiagnosticsTest {
    private fun BehaviorTest.failure(
        id: String,
        text: String,
        code: String,
    ): Diagnostic {
        assertNull(compileText(id, text), "$code: $diagnostics")
        val found = diagnostics.filter { it.code.id == code }
        assertEquals(1, found.size, "$code: $diagnostics")
        return found.single()
    }

    private fun BehaviorTest.warning(
        id: String,
        text: String,
        code: String,
    ): Diagnostic {
        val behavior = compileText(id, text)
        assertNotNull(behavior, "$code: $diagnostics")
        val found = diagnostics.filter { it.code.id == code }
        assertEquals(1, found.size, "$code: $diagnostics")
        assertEquals(Severity.WARNING, found.single().severity)
        return found.single()
    }

    @Test
    @Tag("R-BHV-09")
    fun `MA-BHV-010 target of a transition`() {
        val test = BehaviorTest()
        val found =
            test.failure(
                "target",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        after: 1s -> iddle
                """,
                "MA-BHV-010",
            )
        assertTrue("activity/iddle" in found.message, found.message)
        assertEquals(6, found.source.line)
        assertTrue("did you mean" in found.hint.orEmpty(), found.hint)
    }

    @Test
    @Tag("R-BHV-09")
    fun `MA-BHV-010 target of a choose option`() {
        val test = BehaviorTest()
        val found =
            test.failure(
                "choose",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        choose:
                          options:
                            - lost: 1.0
                      other:
                        after: 1s -> ^idle
                """,
                "MA-BHV-010",
            )
        assertTrue("activity/lost" in found.message, found.message)
    }

    @Test
    @Tag("R-BHV-11")
    fun `MA-BHV-010 a history target without a history ancestor`() {
        val test = BehaviorTest()
        val found =
            test.failure(
                "history",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        after: 1s -> @history
                """,
                "MA-BHV-010",
            )
        assertTrue("history" in found.message, found.message)
    }

    @Test
    @Tag("R-BHV-18")
    fun `MA-BHV-011 unknown words`() {
        val cases =
            mapOf(
                "event" to
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle:
                            after: 1s -> ^idle
                            on: metorite -> idle
                    """,
                "mechanic" to
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle:
                            after: 1s -> ^idle
                            on_enter:
                              - dance{}
                    """,
                "targeter" to
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle:
                            after: 1s -> ^idle
                            on_enter:
                              - sound{s=entity.horse.angry} @ghost
                    """,
                "state" to
                    """
                    regions:
                      activity:
                        initial: idle
                        states:
                          idle:
                            after: 1s -> ^idle
                            class: nope
                    """,
            )
        cases.forEach { (name, text) ->
            val test = BehaviorTest()
            val found = test.failure(name, text, "MA-BHV-011")
            assertTrue(name in found.message || "unknown" in found.message, "$name: ${found.message}")
        }
    }

    @Test
    @Tag("R-BHV-18")
    fun `MA-BHV-012 an animation the model lacks`() {
        val test = BehaviorTest(animations = setOf("idle"))
        val found =
            test.warning(
                "animation",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        animation: idle
                        exit_anim: stand_up
                        after: 1s -> ^idle
                """,
                "MA-BHV-012",
            )
        assertTrue("stand_up" in found.message, found.message)
    }

    @Test
    @Tag("R-BHV-17")
    fun `MA-BHV-020 a cycle of instant transitions`() {
        val test = BehaviorTest()
        val found =
            test.failure(
                "cycle",
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        initial: x
                        states: { x: { final: true } }
                        transitions:
                          - on: done -> b
                      b:
                        initial: y
                        states: { y: { final: true } }
                        transitions:
                          - on: done -> a
                """,
                "MA-BHV-020",
            )
        assertTrue("activity/a -> activity/b -> activity/a" in found.message, found.message)
    }

    @Test
    @Tag("R-BHV-18")
    fun `MA-BHV-030 an unreachable state`() {
        val test = BehaviorTest()
        val found =
            test.warning(
                "unreachable",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        after: 1s -> ^idle
                      lost: {}
                """,
                "MA-BHV-030",
            )
        assertEquals("activity/lost", found.message.substringAfter("the state ").substringBefore(" is"))
    }

    @Test
    @Tag("R-BHV-18")
    fun `MA-BHV-031 a dead end`() {
        val test = BehaviorTest()
        val found =
            test.warning(
                "dead",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle: {}
                """,
                "MA-BHV-031",
            )
        assertTrue("activity/idle" in found.message, found.message)
    }

    @Test
    @Tag("R-BHV-18")
    fun `MA-BHV-040 a hole of a template that nobody filled`() {
        val test = BehaviorTest()
        val found =
            test.failure(
                "abstract",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        abstract: true
                """,
                "MA-BHV-040",
            )
        assertTrue("activity/idle" in found.message, found.message)
    }

    @Test
    @Tag("R-BHV-18")
    fun `an abstract state with content counts as filled`() {
        val test = BehaviorTest()
        assertNotNull(
            test.compileText(
                "abstract",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        abstract: true
                        animation: idle
                        after: 1s -> ^idle
                """,
            ),
        )
        assertTrue(test.codes().none { it == "MA-BHV-040" })
    }

    @Test
    fun `a path of override or remove that does not exist is an error`() {
        val test =
            BehaviorTest(
                additions =
                    mapOf(
                        "base" to
                            """
                            regions:
                              activity:
                                initial: idle
                                states:
                                  idle:
                                    after: 1s -> ^idle
                            """,
                    ),
            )
        assertNull(test.compileText("lost", "extends: base\noverride: { activity.idle.animation: idle }"))
        assertEquals(listOf("MA-CFG-021"), test.codes())
        test.diagnostics.clear()
        assertNull(test.compileText("lost", "extends: base\nremove: [activity.nope]"))
        assertEquals(listOf("MA-CFG-021"), test.codes())
    }

    @Test
    @Tag("R-BHV-01")
    fun `an unknown key of a state or a transition is a warning`() {
        val test = BehaviorTest()
        assertNotNull(
            test.compileText(
                "keys",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        after: 1s -> ^idle
                        animations: idle
                    transitions:
                      - on: petted
                        to: idle
                        too: 1
                """,
            ),
        )
        assertEquals(2, test.codes().count { it == "MA-CFG-020" })
    }
}
