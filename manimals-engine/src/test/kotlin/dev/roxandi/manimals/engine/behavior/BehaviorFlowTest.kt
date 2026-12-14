package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.format
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.manimals.engine.expr.testRegistry
import dev.roxandi.manimals.testkit.VirtualClock
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.PatchApplier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val GRAPH =
    """
    vars:
      count: { type: int, initial: 1 }
      level: { type: double }
      flag: { type: bool }
      pause: { type: duration }
      note: { type: string }
    regions:
      activity:
        initial: idle
        states:
          idle:
            transitions:
              - on: petted -> idle
                do:
    ACTIONS
              - on: damaged -> flee
                priority: 50
          flee:
            after: 2t -> idle
    """.trimIndent()

private fun graph(actions: String) = GRAPH.replace("ACTIONS", actions.trimIndent().prependIndent("              "))

private val petted = BehaviorEvent("petted")

class BehaviorFlowTest {
    private fun harness(actions: String) = RuntimeHarness(graph(actions))

    @Test
    fun `delay moves what follows it in the list`() {
        val test =
            harness(
                """
                - sound{s=a}
                - delay{2t}
                - sound{s=b}
                - delay{time=1t}
                - sound{s=c}
                """,
            )

        assertEquals(listOf("a"), sound(test.tick(petted)))
        assertEquals(emptyList<String>(), sound(test.tick()))
        assertEquals(listOf("b"), sound(test.tick()))
        assertEquals(listOf("c"), sound(test.tick()))
    }

    @Test
    fun `sequence repeat and if run their lists`() {
        val test =
            harness(
                """
                - sequence:
                    - sound{s=a}
                - repeat: 3
                  every: 1t
                  do:
                    - sound{s=r}
                - if: night
                  then:
                    - sound{s=night}
                  else:
                    - sound{s=day}
                """,
            )
        test.values["night"] = false

        assertEquals(listOf("a", "r", "day"), sound(test.tick(petted)))
        assertEquals(listOf("r"), sound(test.tick()))
        assertEquals(listOf("r"), sound(test.tick()))

        test.values["night"] = true
        assertTrue("night" in sound(test.tick(petted)))
    }

    @Test
    fun `random takes one choice by weight and chance may do nothing`() {
        val test =
            harness(
                """
                - random:
                    - { weight: 3, do: [ "sound{s=often}" ] }
                    - sound{s=rare}
                - chance: 0.5
                  do:
                    - sound{s=half}
                """,
            )

        val heard = (1..400).flatMap { sound(test.tick(petted)) }.groupingBy { it }.eachCount()

        assertEquals(400, heard.getValue("often") + heard.getValue("rare"))
        assertTrue(heard.getValue("often") > 2 * heard.getValue("rare"))
        assertTrue(heard.getValue("half") in 140..260)
    }

    @Test
    fun `var sets and adds by the type of the variable`() {
        val test =
            harness(
                """
                - var{name=count, add=2}
                - var{name=level, add=0.5}
                - var{name=flag, set=true}
                - var{name=pause, set=2s}
                - var{name=note, set=hello}
                """,
            )

        assertEquals(emptyList<Intent>(), test.tick(petted))

        assertEquals(3L, test.runtime.varValue("count"))
        assertEquals(0.5, test.runtime.varValue("level"))
        assertEquals(true, test.runtime.varValue("flag"))
        assertEquals("2s", (test.runtime.varValue("pause") as dev.roxandi.manimals.engine.config.Ticks).format())
        assertEquals("hello", test.runtime.varValue("note"))
    }

    @Test
    fun `a value of the wrong type is refused with a warning`() {
        val test =
            harness(
                """
                - var{name=count, set=lots}
                - var{name=flag, add=1}
                """,
            )

        test.tick(petted)

        assertEquals(1L, test.runtime.varValue("count"))
        assertEquals(2, test.warnings.size)
    }

    @Test
    fun `goto moves the region in the same tick`() {
        val test = harness("- goto{state=activity/flee}")

        test.tick(petted)

        assertEquals("activity/flee", test.path())
    }

    @Test
    @Tag("R-BHV-10")
    fun `the cooldown mechanic closes a state for a time`() {
        val test = harness("- cooldown{state=activity/flee, time=5t}")
        test.tick(petted)

        test.tick(BehaviorEvent("damaged"))
        assertEquals("activity/idle", test.path())

        test.ticks(5)
        test.tick(BehaviorEvent("damaged"))
        assertEquals("activity/flee", test.path())
    }

    @Test
    fun `goto to an unknown state is an error`() {
        val test = BehaviorTest()

        test.compileText("bad", graph("- goto{state=activity/nowhere}"))
        assertEquals(listOf("MA-BHV-010"), test.codes())
    }

    @Test
    fun `every mistake of a flow has its own diagnostic`() {
        val cases =
            listOf(
                "- var{name=nothing, set=1}",
                "- { repeat: 0, do: [] }",
                "- { repeat: 101, do: [] }",
                "- { sequence: [], every: 1t }",
                "- { chance: 0.5 }",
                "- { random: 3 }",
                "- { random: [ { weight: -1, do: [] } ] }",
                "- { if: night }",
                "- { if: [1], then: [] }",
                "- { if: nonsense_word, then: [] }",
                "- { sequence: [], delay: soon }",
                "- { chance: 2, do: [] }",
                "- { repeat: 2, every: soon, do: [] }",
                "- { repeat: 2 }",
                "- { repeat: [], do: [] }",
                "- { random: [ unknown_mechanic ] }",
                "- { random: [ { weight: [], do: [] } ] }",
                "- delay{soon}",
                "- var{name=note, set=a} @herd",
                "- { mechanic: goto, state: flee, target: '@herd' }",
            )
        cases.forEach {
            val test = BehaviorTest()
            test.compileText("bad", graph(it))
            assertEquals(1, test.codes().size, "$it ${test.diagnostics}")
        }
    }

    @Test
    fun `goals are checked when there is a registry of them`() {
        val words = behaviorRegistries()
        val goals =
            BehaviorWordRegistry { false }.apply {
                register(BehaviorWord("wander", wordSchema { }))
            }
        val diagnostics = mutableListOf<dev.roxandi.manimals.engine.config.Diagnostic>()
        val compiler =
            BehaviorCompiler(
                emptyMap(),
                BehaviorRegistries(words.mechanics, words.targeters, words.events, words.states, goals),
                ExpressionCompiler(testRegistry(), VirtualClock()) {},
                PatchApplier(emptyList(), DiagnosticSink()),
            )
        val text =
            """
            regions:
              activity:
                states:
                  a: { goal: wander, after: 1s -> b }
                  b: { goal: wnder, after: 1s -> a }
                  c: { goal: "wander more", params: { x: 1 }, after: 1s -> a }
            """.trimIndent()

        compiler.compile("goals", behaviorYaml(text), diagnostics = diagnostics)

        assertEquals(
            listOf("MA-BHV-011", "QL-CFG-021", "QL-CFG-021"),
            diagnostics.map { it.code.id }.filter {
                it !=
                    "MA-BHV-030"
            },
        )
    }

    @Test
    fun `events lists what transitions and reactions listen to`() {
        val triggers = listOf("triggers:", "  - { on: thunder, do: [ 'sound{s=boom}' ] }")
        val behavior = runtimeBehavior((graph("- sound{s=a}").lines() + triggers).joinToString(System.lineSeparator()))

        assertEquals(listOf("petted", "damaged", "thunder"), behavior.events().map { it.name })
    }

    @Test
    fun `goto and cooldown that name nothing and a random without weight do nothing`() {
        val test =
            harness(
                """
                - random:
                    - { weight: 0, do: [ "sound{s=never}" ] }
                    - { weight: 0, do: [ "sound{s=never}" ] }
                - { random: [ { do: [ "sound{s=one}" ] } ] }
                - goto{state=activity/idle}
                """,
            )

        assertEquals(listOf("one"), sound(test.tick(petted)))
    }

    @Test
    fun `a wait of a choose is finished after a restart without a transition`() {
        val text =
            """
            regions:
              activity:
                initial: a
                states:
                  a:
                    exit_anim: out
                    choose: { options: [ b: 1 ] }
                  b:
                    on_enter:
                      - sound{s=b}
                    after: 1m -> a
            """.trimIndent()
        val first = RuntimeHarness(text, waits = mapOf("out" to 5L))
        first.tick()
        val snapshot = first.runtime.snapshot()
        assertEquals(EnteringSnapshot(0), snapshot.entering["activity"])

        val second = RuntimeHarness(text, snapshot = snapshot)

        assertEquals(listOf("b"), sound(second.tick()))
    }

    @Test
    fun `params belong to a state with a class`() {
        val test = BehaviorTest()
        val ok =
            test.compileText(
                "ok",
                """
                regions:
                  activity:
                    states:
                      a: { class: "manimals:breath_attack", params: { range: 4 }, after: 1s -> a }
                """.trimIndent(),
            )
        assertEquals(mapOf("range" to "4"), ok?.state("activity/a")?.params)
        listOf("params: 3", "params: { x: 1 }").forEach {
            val bad = BehaviorTest()
            bad.compileText("bad", "regions: { activity: { states: { a: { $it, after: 1s -> a } } } }")
            assertEquals(listOf("QL-CFG-021"), bad.codes(), it)
        }
    }
}
