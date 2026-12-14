package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueRange
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private val SMALL =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            animation: idle
            final: false
            abstract: false
            history: shallow
            tags: ['#resting']
            min_time: 1s
            after: 1s -> ^idle
            choose:
              options:
                - other: 0.5
          other:
            animation: walk
            after: 1s -> ^idle
        transitions:
          - on: petted -> other
    """.trimIndent()

@Suppress("LargeClass")
class BehaviorEdgeCasesTest {
    private fun BehaviorTest.messages() = diagnostics.map { "${it.code.id} ${it.pos}: ${it.message}" }

    private fun BehaviorTest.ok(
        id: String,
        text: String,
    ): CompiledBehavior {
        val behavior = compileText(id, text)
        assertEquals(emptyList<String>(), messages())
        return checkNotNull(behavior)
    }

    private fun BehaviorTest.fails(
        id: String,
        text: String,
        vararg codes: String,
    ) {
        assertNull(compileText(id, text), messages().toString())
        val found = diagnostics.map { it.code.id }.toSet()
        assertTrue(found.containsAll(codes.toList()), messages().toString())
    }

    private fun small(text: String = SMALL) = BehaviorTest(additions = mapOf("base" to text))

    @Test
    fun `add_templates appends behavior templates`() {
        val test =
            BehaviorTest(
                additions =
                    mapOf(
                        "base" to SMALL,
                        "extra" to
                            """
                            regions:
                              activity:
                                states:
                                  extra:
                                    animation: idle
                                    after: 1s -> ^idle
                            """.trimIndent(),
                    ),
            )
        val behavior =
            test.ok(
                "t",
                """
                extends: base
                add_templates: extra
                add:
                  activity.transitions:
                    - on: petted -> extra
                """,
            )
        assertNotNull(behavior.state("activity/extra"))
    }

    @Test
    fun `add_templates works with a list and with an extends list`() {
        val test =
            BehaviorTest(
                additions =
                    mapOf(
                        "base" to SMALL,
                        "a" to "regions: { activity: { states: { a: { after: 1s -> ^idle } } } }",
                        "b" to "regions: { activity: { states: { b: { after: 1s -> ^idle } } } }",
                    ),
            )
        val behavior =
            test.ok(
                "t",
                """
                extends: [base]
                add_templates: [a, b]
                add:
                  activity.transitions:
                    - on: petted -> a
                    - on: petted -> b
                """,
            )
        assertNotNull(behavior.state("activity/a"))
        assertNotNull(behavior.state("activity/b"))
    }

    @Test
    fun `a wrong add_templates is an error`() {
        val test = small()
        test.fails("t", "extends: base\nadd_templates: 5", "QL-CFG-021")
        test.diagnostics.clear()
        test.fails("t", "extends: 5\nadd_templates: [x]", "QL-CFG-021")
    }

    @Test
    fun `override replaces a property, a map and a state`() {
        val test = small()
        val behavior =
            test.ok(
                "t",
                """
                extends: base
                override:
                  activity.states.idle.animation: walk
                  activity.states.idle.choose: { options: [ { idle: 1.0 } ] }
                  activity.states.other: { animation: sniff }
                """,
            )
        assertEquals("walk", behavior.state("activity/idle")!!.animation)
        assertEquals(
            1,
            behavior
                .state("activity/idle")!!
                .choose!!
                .options.size,
        )
        assertEquals("sniff", behavior.state("activity/other")!!.animation)
    }

    @Test
    fun `override and add of a broken form are errors`() {
        val test = small()
        test.fails("t", "extends: base\noverride: 5", "QL-CFG-021")
        test.diagnostics.clear()
        test.fails("t", "extends: base\nadd: 5", "QL-CFG-021")
    }

    @Test
    fun `add can merge a map and append a list`() {
        val test = small()
        val behavior =
            test.ok(
                "t",
                """
                extends: base
                add:
                  activity.states.other:
                    tags: ['#lazy']
                  activity.transitions:
                    - on: petted -> other
                """,
            )
        assertEquals(setOf("lazy"), behavior.state("activity/other")!!.tags)
        assertEquals(2, behavior.region("activity")!!.transitions.size)
    }

    @Test
    fun `add over a single value is an error`() {
        small().fails("t", "extends: base\nadd: { activity.initial: 5 }", "QL-CFG-021")
    }

    @Test
    fun `remove of a map key and of a missing path`() {
        val test = small()
        val behavior = test.ok("t", "extends: base\nremove: [activity.states.idle.animation]")
        assertNull(behavior.state("activity/idle")!!.animation)
        test.diagnostics.clear()
        test.fails("t", "extends: base\nremove: [activity.idle.choose.options.nope]", "QL-CFG-021")
    }

    @Test
    fun `a transition in the string form of the grammar`() {
        val behavior =
            small()
                .ok(
                    "t",
                    """
                    extends: base
                    add:
                      activity.transitions:
                        - "on: petted -> other"
                        - "when: bravery < 0.5 -> other"
                        - "after: 2s..3s -> other"
                    """,
                )
        val added = behavior.region("activity")!!.transitions.drop(1)
        assertEquals(3, added.size)
        assertEquals("activity/other", added[0].target)
        assertTrue(added[1].trigger is Trigger.When)
        assertEquals(ValueRange(Ticks(40), Ticks(60)), (added[2].trigger as Trigger.After).ticks)
    }

    @Test
    fun `a transition without an arrow is an error`() {
        small().fails(
            "t",
            """
            extends: base
            add:
              activity.transitions:
                - on: petted
            """,
            "QL-CFG-021",
        )
    }

    @Test
    fun `a string transition with an unknown trigger is an error`() {
        small().fails(
            "t",
            """
            extends: base
            add:
              activity.transitions:
                - "sometimes: petted -> other"
            """,
            "QL-CFG-021",
        )
    }

    @Test
    fun `a long transition with when and after`() {
        val behavior =
            small()
                .ok(
                    "t",
                    """
                    extends: base
                    add:
                      activity.transitions:
                        - when: bravery < 0.5
                          to: other
                        - after: 2s
                          to: idle
                        - after: 2s..3s
                          to: idle
                          priority: 3
                          chance: 0.4
                    """,
                )
        val added = behavior.region("activity")!!.transitions.drop(1)
        assertEquals(3, added.size)
        assertEquals(ValueRange(Ticks(40), Ticks(40)), (added[1].trigger as Trigger.After).ticks)
        assertEquals(3, added[2].priority)
        assertEquals(0.4, added[2].chance)
    }

    @Test
    fun `long transitions with a missing or doubled trigger are errors`() {
        val test = small()
        test.fails("t", "extends: base\nadd: { activity.transitions: [ { to: idle } ] }", "MA-CFG-022")
        test.diagnostics.clear()
        test.fails(
            "t",
            "extends: base\nadd: { activity.transitions: [ { on: petted, when: bravery < 1 } ] }",
            "QL-CFG-021",
        )
    }

    @Test
    fun `long transition errors`() {
        val cases =
            listOf(
                "add: { activity.transitions: [ { on: petted } ] }" to "QL-CFG-021",
                "add: { activity.transitions: [ { on: petted, to: [a] } ] }" to "QL-CFG-021",
                "add: { activity.transitions: [ { on: petted, to: idle, if: [a] } ] }" to "QL-CFG-021",
                "add: { activity.transitions: [ { on: petted, to: idle, chance: later } ] }" to "QL-CFG-021",
                "add: { activity.transitions: [ { on: petted, to: idle, priority: much } ] }" to "QL-CFG-021",
                "add: { activity.transitions: [ { when: [a], to: idle } ] }" to "QL-CFG-021",
                "add: { activity.transitions: [ { on: [a], to: idle } ] }" to "QL-CFG-021",
            )
        cases.forEach { (text, code) ->
            val test = small()
            test.fails("t", "extends: base\n$text", code)
        }
    }

    @Test
    fun `targets that are not state paths are MA-BHV-010`() {
        listOf("a..b", "^", "@history").forEach { target ->
            val test = small()
            test.fails(
                "t",
                "extends: base\nadd: { activity.transitions: [ { on: petted, to: '$target' } ] }",
                "MA-BHV-010",
            )
        }
    }

    @Test
    fun `choose with every key and its defaults`() {
        val behavior =
            small()
                .ok(
                    "t",
                    """
                    extends: base
                    override:
                      activity.states.idle.choose:
                        inertia: 0.5
                        noise: 0.1
                        threshold: 0.2
                        every: 5s
                        options:
                          - idle: 1.0 ?night
                          - other: 2.0
                    """,
                )
        val choose = behavior.state("activity/idle")!!.choose!!
        assertEquals(0.5, choose.inertia)
        assertEquals(0.1, choose.noise)
        assertEquals(0.2, choose.threshold)
        assertEquals(Ticks(100), choose.every)
        assertEquals(2, choose.options.size)
    }

    @Test
    fun `choose errors`() {
        val cases =
            listOf(
                "override: { activity.states.idle.choose: 5 }" to "QL-CFG-021",
                "override: { activity.states.idle.choose: { inertia: 0.1 } }" to "MA-CFG-022",
                "override: { activity.states.idle.choose: { options: [] } }" to "QL-CFG-021",
                "override: { activity.states.idle.choose: { options: [ 5 ] } }" to "QL-CFG-021",
                "override: { activity.states.idle.choose: { options: [ { idle: 1, other: 2 } ] } }" to "QL-CFG-021",
                "override: { activity.states.idle.choose: { options: [ { 'Bad Name': 1 } ] } }" to "QL-CFG-021",
                "override: { activity.states.idle.choose: { options: [ { idle: 1 ? } ] } }" to "QL-CFG-021",
                "override: { activity.states.idle.choose: { inertia: later, options: [ { idle: 1 } ] } }" to
                    "QL-CFG-021",
                "override: { activity.states.idle.choose: { every: soon, options: [ { idle: 1 } ] } }" to "QL-CFG-021",
            )
        cases.forEach { (text, code) ->
            val test = small()
            test.fails("t", "extends: base\n$text", code)
        }
    }

    @Test
    fun `vars of all types`() {
        val behavior =
            small()
                .ok(
                    "t",
                    """
                    extends: base
                    vars:
                      count: { type: int, initial: 3, decay: 1/s, ttl: 1m }
                      ratio: { type: double, initial: 0.5 }
                      flag: { type: bool, initial: true }
                      name: { type: string, initial: bob }
                      wait: { type: duration, initial: 2s }
                      home: { type: location, initial: 'world,1,2,3' }
                      pet: { type: entity, initial: 'uuid' }
                    """,
                )
        assertEquals(VarType.INT, behavior.vars.getValue("count").type)
        assertEquals(3L, behavior.vars.getValue("count").initial)
        assertEquals(0.5, behavior.vars.getValue("ratio").initial)
        assertEquals(true, behavior.vars.getValue("flag").initial)
        assertEquals("bob", behavior.vars.getValue("name").initial)
        assertEquals(Ticks(40), behavior.vars.getValue("wait").initial)
        assertEquals("world,1,2,3", behavior.vars.getValue("home").initial)
        assertEquals("uuid", behavior.vars.getValue("pet").initial)
    }

    @Test
    fun `vars errors`() {
        val cases =
            listOf(
                "vars: 5" to "QL-CFG-021",
                "vars: { a: 5 }" to "QL-CFG-021",
                "vars: { 'Bad Name': { type: int } }" to "QL-CFG-021",
                "vars: { a: {} }" to "QL-CFG-021",
                "vars: { a: { type: money } }" to "QL-CFG-021",
                "vars: { a: { type: int, initial: 1.5 } }" to "QL-CFG-021",
                "vars: { a: { type: int, initial: x } }" to "QL-CFG-021",
                "vars: { a: { type: double, initial: x } }" to "QL-CFG-021",
                "vars: { a: { type: bool, initial: x } }" to "QL-CFG-021",
                "vars: { a: { type: string, decay: 1/s } }" to "QL-CFG-021",
                "vars: { a: { type: int, ttl: soon } }" to "QL-CFG-021",
            )
        cases.forEach { (text, code) ->
            val test = small()
            test.fails("t", "extends: base\n$text", code)
        }
        val warned = small()
        assertNotNull(warned.compileText("t", "extends: base\nvars: { a: { type: int, wow: 1 } }"))
        assertEquals(listOf("QL-CFG-020"), warned.diagnostics.map { it.code.id })
    }

    @Test
    fun `trigger reactions and their errors`() {
        val behavior =
            small()
                .ok(
                    "t",
                    """
                    extends: base
                    triggers:
                      - on: petted
                        do: sound{s=entity.horse.angry}
                    """,
                )
        assertEquals(
            "petted",
            behavior.triggers
                .single()
                .event.name,
        )

        val cases =
            listOf(
                "triggers: 5" to "QL-CFG-021",
                "triggers: [ 5 ]" to "QL-CFG-021",
                "triggers: [ { do: [] } ]" to "MA-CFG-022",
                "triggers: [ { on: petted } ]" to "MA-CFG-022",
                "triggers: [ { on: petted, if: [a], do: [] } ]" to "QL-CFG-021",
            )
        cases.forEach { (text, code) ->
            val test = small()
            test.fails("t", "extends: base\n$text", code)
        }
        val warned = small()
        assertNotNull(warned.compileText("t", "extends: base\ntriggers: [ { on: petted, do: [], wow: 1 } ]"))
        assertEquals(listOf("QL-CFG-020"), warned.diagnostics.map { it.code.id })
    }

    @Test
    fun `on_tick with its errors`() {
        val behavior =
            small()
                .ok(
                    "t",
                    """
                    extends: base
                    add:
                      activity.states.idle.on_tick{every=2s}:
                        - sound{s=entity.horse.angry}
                    """,
                )
        assertEquals(
            Ticks(40),
            behavior
                .state("activity/idle")!!
                .onTick
                .single()
                .every,
        )

        val cases =
            listOf(
                """
                extends: base
                add:
                  activity.states.idle.on_tick:
                    - 'sound{s=entity.horse.angry}'
                """.trimIndent() to "MA-CFG-022",
                """
                extends: base
                add:
                  activity.states.idle.on_tick{every=soon}:
                    - 'sound{s=entity.horse.angry}'
                """.trimIndent() to "QL-CFG-021",
            )
        cases.forEach { (text, code) ->
            val test = small()
            test.fails("t", text, code)
        }
        val broken = small()
        broken.fails(
            "t",
            """
            extends: base
            override:
              "activity.states.idle.on_tick{": [ 'sound{s=entity.horse.angry}' ]
            """.trimIndent(),
            "QL-CFG-021",
        )
    }

    @Test
    fun `wrong state values`() {
        val cases =
            listOf(
                "override: { activity.states.idle.final: yes }",
                "override: { activity.states.idle.abstract: yes }",
                "override: { activity.states.idle.history: sometimes }",
                "override: { activity.states.idle.history: 5 }",
                "override: { activity.states.idle.tags: { a: b } }",
                "override: { activity.states.idle.animation: [a] }",
                "override: { activity.states.idle.min_time: soon }",
                "override: { activity.states.idle.initial: [a] }",
                "override: { activity.states.idle.states: {} }",
                "override: { activity.initial: nope }",
                "add: { activity.states.idle.initial: [a] }",
                "add: { activity.states.idle.states: {} }",
            )
        cases.forEach { text ->
            val test = small()
            test.fails("t", "extends: base\n$text", "QL-CFG-021")
        }
    }

    @Test
    fun `a leaf cannot declare an initial state`() {
        small().fails(
            "t",
            """
            extends: base
            add:
              activity.states.other.initial: idle
            """,
            "QL-CFG-021",
        )
    }

    @Test
    fun `structures that are not maps`() {
        val cases =
            listOf(
                "regions: { activity: 5 }" to "QL-CFG-021",
                "regions: { 'Bad Name': { states: { a: {} } } }" to "QL-CFG-021",
                "regions: { activity: { states: { idle: 5 } } }" to "QL-CFG-021",
                "regions: { activity: { states: { 'Bad Name': {} } } }" to "QL-CFG-021",
                "regions: { activity: { states: 5 } }" to "QL-CFG-021",
            )
        cases.forEach { (text, code) ->
            val test = BehaviorTest()
            test.fails("t", text, code)
        }
    }

    @Test
    fun `a state list of actions and its transitions can be a single map`() {
        val behavior =
            small()
                .ok(
                    "t",
                    """
                    extends: base
                    add:
                      activity.states.idle.transitions:
                        on: petted
                        to: other
                    """,
                )
        assertEquals(2, behavior.state("activity/idle")!!.transitions.size)
    }

    @Test
    fun `a transition list item that is a list is an error`() {
        small().fails("t", "extends: base\nadd: { activity.transitions: [ [a] ] }", "QL-CFG-021")
    }

    @Test
    fun `targets of a nested state are relative to its parent`() {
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
                            after: 5s -> ^idle
                            states:
                              chew:
                                after: 1s -> doze
                              doze:
                                after: 1s -> chew
                          idle:
                            after: 10s -> ^idle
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
        assertEquals(
            "activity/rest/chew",
            behavior
                .state("activity/rest/doze")!!
                .transitions
                .single()
                .target,
        )
    }

    @Test
    fun `a history target picks the nearest composite ancestor`() {
        val behavior =
            BehaviorTest()
                .ok(
                    "t",
                    """
                    regions:
                      activity:
                        initial: outer
                        states:
                          outer:
                            initial: inner
                            history: shallow
                            states:
                              inner:
                                initial: deep
                                history: deep
                                states:
                                  deep:
                                    after: 1s -> @history
                    """.trimIndent(),
                )
        assertEquals(
            "activity/outer/inner",
            behavior
                .state("activity/outer/inner/deep")!!
                .transitions
                .single()
                .target,
        )
    }

    @Test
    fun `a cycle of done transitions does not stop the search of the next region`() {
        val test =
            BehaviorTest()
        val behavior =
            test.ok(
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
                  mood:
                    initial: calm
                    states:
                      calm:
                        after: 1s -> ^calm
                """.trimIndent(),
            )
        assertNotNull(behavior)
    }
}
