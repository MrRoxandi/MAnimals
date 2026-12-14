package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Ticks
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private val TINY =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            animation: idle
            after: 1s -> ^idle
          other:
            animation: walk
            after: 1s -> ^idle
        transitions:
          - on: petted -> other
      mood:
        initial: calm
        states:
          calm: {}
        transitions:
          - on: petted -> calm
    """.trimIndent()

class BehaviorMoreTest {
    private fun BehaviorTest.fails(
        id: String,
        text: String,
        vararg codes: String,
    ) {
        assertNull(compileText(id, text), "$text -> " + diagnostics.joinToString { "${it.code.id} ${it.message}" })
        val found = diagnostics.map { it.code.id }.toSet()
        assertTrue(found.containsAll(codes.toList()), diagnostics.joinToString { "${it.code.id} ${it.message}" })
    }

    private fun BehaviorTest.ok(
        id: String,
        text: String,
    ): CompiledBehavior {
        val behavior = compileText(id, text)
        assertEquals(emptyList<String>(), diagnostics.map { "${it.code.id} ${it.message}" })
        return checkNotNull(behavior)
    }

    private fun tiny() = BehaviorTest(additions = mapOf("base" to TINY))

    @Test
    fun `sugar errors`() {
        val cases =
            listOf(
                "emotions: 5" to "QL-CFG-021",
                "emotions: { owner_return: [a] }" to "QL-CFG-021",
                "emotions: { nope: calm }" to "MA-BHV-011",
                "idle_variants: { a: b }" to "QL-CFG-021",
            )
        cases.forEach { (text, code) ->
            val test = tiny()
            test.fails("t", "extends: base\n$text", code)
        }
    }

    @Test
    fun `sugar needs its regions`() {
        val moodOnly = BehaviorTest()
        moodOnly.fails(
            "t",
            """
            regions:
              mood:
                initial: calm
                states: { calm: {} }
            emotions: { owner_return: calm }
            idle_variants: [a]
            """.trimIndent(),
            "QL-CFG-021",
        )

        val noMood = BehaviorTest()
        noMood.fails(
            "t",
            """
            regions:
              activity:
                initial: idle
                states: { idle: { after: 1s -> ^idle } }
            emotions: { owner_return: calm }
            idle_variants: [snort]
            """.trimIndent(),
            "QL-CFG-021",
        )
    }

    @Test
    fun `idle variants of a single name and of a missing idle state`() {
        val test = tiny()
        assertEquals(
            listOf("snort"),
            test.ok("t", "extends: base\nidle_variants: snort").state("activity/idle")!!.animationVariants,
        )

        val noIdle = BehaviorTest()
        noIdle.fails(
            "t",
            """
            regions:
              activity:
                initial: other
                states: { other: { after: 1s -> ^other } }
            idle_variants: [snort]
            """.trimIndent(),
            "QL-CFG-021",
        )
    }

    @Test
    fun `changes of a single path and of nothing`() {
        val test = tiny()
        test.fails("t", "extends: base\nremove: activity.nope", "QL-CFG-021")
        test.diagnostics.clear()
        test.fails("t", "extends: base\nremove: []", "QL-CFG-021")
        test.diagnostics.clear()
        test.fails("t", "extends: base\noverride: { activity.states.idle.animation.deeper: 1 }", "QL-CFG-021")
    }

    @Test
    fun `states that live under an asserting ancestor are not dead ends`() {
        val behavior =
            BehaviorTest()
                .ok(
                    "t",
                    """
                    regions:
                      activity:
                        initial: rest
                        states:
                          rest:
                            initial: chew
                            interrupts:
                              - on: petted -> ^rest
                            states:
                              chew: {}
                    """.trimIndent(),
                )
        assertNotNull(behavior)
    }

    @Test
    fun `a composite with interrupts and choose keeps its children`() {
        val behavior =
            BehaviorTest()
                .ok(
                    "t",
                    """
                    regions:
                      activity:
                        initial: rest
                        states:
                          rest:
                            initial: chew
                            choose:
                              options:
                                - chew: 1.0
                            states:
                              chew: {}
                    """.trimIndent(),
                )
        assertNotNull(behavior)
    }

    @Test
    fun `history, initial and names that are not scalars`() {
        val cases =
            listOf(
                "add: { activity.states.idle.history: [a] }" to "QL-CFG-021",
                "add: { activity.initial: [a] }" to "QL-CFG-021",
                "add: { activity.states.idle.tags: resting }" to "",
                "add: { activity.states.idle.posture: [a] }" to "QL-CFG-021",
                "add: { activity.states.idle.class: [a] }" to "QL-CFG-021",
                "add: { activity.states.idle.goal: [a] }" to "QL-CFG-021",
                "add: { activity.states.idle.final: [a] }" to "QL-CFG-021",
                "add: { activity.states.idle.after: { a: 1 } }" to "QL-CFG-021",
            )
        cases.forEach { (text, code) ->
            val test = tiny()
            val behavior = test.compileText("t", "extends: base\n$text")
            if (code.isEmpty()) {
                assertNotNull(behavior, test.diagnostics.toString())
            } else {
                assertNull(behavior, text)
                assertTrue(code in test.diagnostics.map { it.code.id }, test.diagnostics.toString())
            }
        }
    }

    @Test
    fun `a number of choose and a priority that are not scalars`() {
        val test = tiny()
        test.fails(
            "t",
            "extends: base\noverride: { activity.states.idle.choose: { inertia: [a], options: [ { idle: 1 } ] } }",
            "QL-CFG-021",
        )
        test.diagnostics.clear()
        test.fails(
            "t",
            "extends: base\nadd: { activity.transitions: [ { on: petted, to: other, priority: [a] } ] }",
            "QL-CFG-021",
        )
    }

    @Test
    fun `an option without a score and an empty score`() {
        val test = tiny()
        test.fails(
            "t",
            "extends: base\noverride: { activity.states.idle.choose: { options: [ { idle: ?night } ] } }",
            "QL-CFG-021",
        )
    }

    @Test
    fun `on_tick with extra arguments and a single action`() {
        val behavior =
            tiny()
                .ok(
                    "t",
                    """
                    extends: base
                    add:
                      activity.states.idle.on_tick{every=2s, extra=1}:
                        sound{s=entity.horse.angry}
                    """,
                )
        assertEquals(
            1,
            behavior
                .state("activity/idle")!!
                .onTick
                .single()
                .actions.size,
        )
    }

    @Test
    fun `a trigger with a single action and with an unknown event`() {
        val test = tiny()
        val behavior =
            test.ok(
                "t",
                """
                extends: base
                triggers:
                  - on: petted
                    do: sound{s=entity.horse.angry}
                """.trimIndent(),
            )
        assertEquals(
            1,
            behavior.triggers
                .single()
                .actions.size,
        )

        test.diagnostics.clear()
        test.fails("t", "extends: base\ntriggers: [ { on: nope, do: [] } ]", "MA-BHV-011")
    }

    @Test
    fun `a state transition that is a map is an error`() {
        tiny().fails(
            "t",
            """
            extends: base
            add:
              activity.states.idle.on:
                damaged: other
            """,
            "QL-CFG-021",
        )
    }

    @Test
    fun `a target from the root with a nested path`() {
        val behavior =
            BehaviorTest()
                .ok(
                    "t",
                    """
                    regions:
                      activity:
                        initial: rest
                        states:
                          rest:
                            initial: chew
                            states:
                              chew:
                                after: 1s -> ^rest/doze
                              doze:
                                after: 1s -> ^rest/chew
                    """.trimIndent(),
                )
        assertEquals(
            "activity/rest/doze",
            behavior
                .state("activity/rest/chew")!!
                .transitions
                .single()
                .target,
        )
    }

    @Test
    fun `add_templates variations`() {
        val test = tiny()
        val scalar = test.ok("t", "extends: base\nadd_templates: ~")
        assertNotNull(scalar.state("activity/idle"))

        test.diagnostics.clear()
        val empty = test.ok("t", "extends: base\nadd_templates: [~]")
        assertNotNull(empty.state("activity/idle"))

        test.diagnostics.clear()
        test.fails("t", "extends: { a: 1 }\nadd_templates: [a]", "QL-CFG-021")
        test.diagnostics.clear()
        test.fails("t", "extends: base\nadd_templates: [5]", "QL-CFG-021")
    }

    @Test
    fun `noise and threshold that are not numbers`() {
        listOf("noise", "threshold").forEach { key ->
            val test = tiny()
            test.fails(
                "t",
                "extends: base\noverride: { activity.states.idle.choose: { $key: [a], options: [ { idle: 1 } ] } }",
                "QL-CFG-021",
            )
        }
    }

    @Test
    fun `options that are not maps or have no value`() {
        val cases =
            listOf(
                "override: { activity.states.idle.choose: { options: [ 5 ] } }",
                "override: { activity.states.idle.choose: { options: [ { idle: } ] } }",
                "override: { activity.states.idle.choose: { options: [ { idle: '?night' } ] } }",
                "override: { activity.states.idle.choose: { options: { idle: 1.0 } } }",
            )
        cases.forEach { text ->
            val test = tiny()
            test.fails("t", "extends: base\n$text", "QL-CFG-021")
        }
    }

    @Test
    fun `an initial state may be the first child and must exist`() {
        val test = tiny()
        val behavior =
            checkNotNull(
                test.compileText(
                    "t",
                    """
                    extends: base
                    add:
                      activity.states.group:
                        states:
                          one: { final: true }
                          two: { final: true }
                      activity.transitions:
                        - on: petted -> group
                    """,
                ),
            ) { test.diagnostics.toString() }
        assertEquals("activity/group/one", behavior.state("activity/group")!!.initial!!.path)

        val missing = tiny()
        missing.fails(
            "t",
            """
            extends: base
            add:
              activity.states.group:
                initial: nope
                states:
                  one: { final: true }
              activity.transitions:
                - on: petted -> group
            """.trimIndent(),
            "QL-CFG-021",
        )
    }

    @Test
    fun `a state that is added without its states key is a warning`() {
        val test = tiny()
        val behavior = test.compileText("t", "extends: base\nadd: { activity.new: { after: 1s -> ^idle } }")
        assertNotNull(behavior)
        assertEquals(listOf("QL-CFG-020"), test.diagnostics.map { it.code.id })
    }

    @Test
    fun `a state with interrupts keeps its children`() {
        val behavior =
            BehaviorTest()
                .ok(
                    "t",
                    """
                    regions:
                      activity:
                        initial: rest
                        states:
                          rest:
                            initial: chew
                            interrupts:
                              - on: petted -> ^rest
                            states:
                              chew: {}
                    """.trimIndent(),
                )
        assertNotNull(behavior)
    }

    @Test
    fun `a cycle with one state is found and an acyclic done chain is not`() {
        val cycle =
            BehaviorTest()
        cycle.fails(
            "t",
            """
            regions:
              activity:
                initial: a
                states:
                  a:
                    initial: x
                    states: { x: { final: true } }
                    transitions:
                      - on: done -> a
            """.trimIndent(),
            "MA-BHV-020",
        )

        val test = BehaviorTest()
        val behavior =
            test.compileText(
                "t",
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
                        after: 1s -> ^b
                """.trimIndent(),
            )
        assertNotNull(behavior)
        assertEquals(emptyList<String>(), test.diagnostics.map { it.code.id })
    }

    @Test
    fun `removing an invalid single path`() {
        val test = tiny()
        test.fails("t", "extends: base\nremove: 5", "QL-CFG-021")
        test.diagnostics.clear()
    }

    @Test
    fun `a leaf under an ancestor without exits leaves the region to move`() {
        val behavior =
            BehaviorTest()
                .ok(
                    "t",
                    """
                    regions:
                      activity:
                        initial: group
                        interrupts:
                          - on: petted -> ^group
                        states:
                          group:
                            initial: leaf
                            states:
                              leaf: {}
                    """.trimIndent(),
                )
        assertNotNull(behavior)
    }

    @Test
    fun `a region without initial starts with its first state and choose defaults its period`() {
        val behavior =
            BehaviorTest()
                .ok(
                    "t",
                    """
                    regions:
                      activity:
                        states:
                          idle:
                            after: 1s -> ^idle
                            choose:
                              options:
                                - idle: 1.0
                    """.trimIndent(),
                )
        assertEquals("activity/idle", behavior.region("activity")!!.initial.path)
        assertEquals(Ticks(40), behavior.state("activity/idle")!!.choose!!.every)
    }

    @Test
    fun `invalid values of a long transition`() {
        val cases =
            listOf(
                "add: { activity.transitions: [ { after: soon, to: idle } ] }" to "QL-CFG-021",
                "add: { activity.transitions: [ { after: 5s..1s, to: idle } ] }" to "QL-CFG-021",
                "add: { activity.transitions: [ { when: 'night &', to: idle } ] }" to "QL-EXP-005",
                "add: { activity.transitions: [ { on: petted, to: idle, if: 'night &' } ] }" to "QL-EXP-005",
                "add: { activity.transitions: [ { on: petted, to: idle, chance: 5 } ] }" to "QL-CFG-021",
                "add: { activity.transitions: [ { on: petted, to: idle, priority: 1.5 } ] }" to "QL-CFG-021",
            )
        cases.forEach { (text, code) ->
            val test = tiny()
            test.fails("t", "extends: base\n$text", code)
        }
    }

    @Test
    fun `an absent plugin in the long form of an action`() {
        val test = tiny()
        val behavior =
            test.compileText(
                "t",
                """
                extends: base
                add:
                  activity.states.idle.on_enter:
                    - mechanic: seasonal
                      type: winter
                """.trimIndent(),
            )
        assertNotNull(behavior)
        assertEquals(listOf("MA-CFG-030"), test.diagnostics.map { it.code.id })
    }

    @Test
    fun `a flag and a name list of the wrong shape`() {
        val test = tiny()
        test.fails("t", "extends: base\noverride: { activity.states.idle.final: { a: 1 } }", "QL-CFG-021")
        test.diagnostics.clear()
        test.fails("t", "extends: base\noverride: { activity.states.idle.tags: [ { a: 1 } ] }", "QL-CFG-021")
    }

    @Test
    fun `an animation of an absent plugin event is a warning`() {
        val test = BehaviorTest()
        val behavior =
            test.compileText(
                "t",
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        after: 1s -> ^idle
                    transitions:
                      - on: season_change
                        to: idle
                """.trimIndent(),
            )
        assertNotNull(behavior)
        assertEquals(listOf("MA-CFG-030"), test.diagnostics.map { it.code.id })
    }
}
