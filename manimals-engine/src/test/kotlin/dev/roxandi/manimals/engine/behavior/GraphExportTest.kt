package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.testkit.GoldenFile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Suppress("StringShouldBeRawString")
class GraphExportTest {
    @Test
    @Tag("R-BHV-03")
    fun `the mermaid of the grazer example`() {
        val test = BehaviorTest()
        val behavior = checkNotNull(test.compileFixture("grazer")) { test.diagnostics.toString() }
        GoldenFile.assertMatches("grazer.mmd", BehaviorGraph.mermaid(behavior))
    }

    @Test
    @Tag("R-BHV-09")
    fun `dot carries the source of every node and edge`() {
        val test = BehaviorTest()
        val behavior = checkNotNull(test.compileFixture("grazer"))
        val dot = BehaviorGraph.dot(behavior)
        assertTrue(dot.startsWith("digraph \"grazer\" {"))
        assertTrue(""" "activity/idle" [label="activity/idle\nbehaviors/grazer.yml:9:7"] """.trim() in dot)
        assertTrue("\"activity/graze\" [label=\"activity/graze" in dot)
        assertTrue("-> \"activity/graze\" [label=\"choose" in dot)
        assertTrue("region\"" in dot)
    }

    @Test
    @Tag("R-BHV-06")
    fun `every kind of trigger and guard is labelled`() {
        val test = BehaviorTest()
        val behavior =
            checkNotNull(
                test.compileText(
                    "labels",
                    """
                    regions:
                      activity:
                        initial: a
                        transitions:
                          - on: damaged{by=player}
                            to: b
                            if: bravery < 0.5
                            chance: 0.3
                          - when: night
                            to: b
                          - after: 2s..3s
                            to: b
                          - on: done
                            to: b
                        states:
                          a:
                            initial: x
                            states: { x: { final: true } }
                            choose:
                              options:
                                - x: 1.0 ?night
                          b:
                            after: 1s -> ^b
                    """,
                ),
            ) { test.diagnostics.joinToString { "${it.code.id} ${it.message}" } }
        assertEquals(emptyList<String>(), test.diagnostics.map { it.message })
        val mermaid = BehaviorGraph.mermaid(behavior)
        listOf(
            "on damaged{by=player}",
            "?bravery < 0.5",
            "(chance 0.3)",
            "when night",
            "after 2s..3s",
            "done",
            "choose 1.0 ?night",
        ).forEach { assertTrue(it in mermaid, it) }
        val dot = BehaviorGraph.dot(behavior)
        assertTrue("on damaged{by=player}" in dot)
        assertTrue("?night" in dot)
    }

    @Test
    @Tag("R-BHV-09")
    fun `an option without a guard is labelled without one`() {
        val test = BehaviorTest()
        val behavior =
            checkNotNull(
                test.compileText(
                    "plain",
                    """
                    regions:
                      activity:
                        initial: a
                        states:
                          a:
                            choose:
                              options:
                                - b: 2.0
                                - b: 1.0 ?night
                          b: {}
                    """,
                ),
            ) { test.diagnostics.joinToString { "${it.code.id} ${it.message}" } }
        val dot = BehaviorGraph.dot(behavior)
        assertTrue("choose 2.0" in dot, dot)
        assertTrue("choose 1.0 ?night" in dot, dot)
    }
}
