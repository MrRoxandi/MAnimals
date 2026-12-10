package dev.roxandi.manimals.engine.behavior

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class BehaviorRuntimeTimingTest {
    @Test
    @Tag("R-BHV-10")
    fun `max_time of an initial composite state enters it again instead of looping`() {
        val harness =
            RuntimeHarness(
                """
                regions:
                  activity:
                    states:
                      rest:
                        max_time: 1s
                        on_enter: ["sound{s=lie}"]
                        states:
                          chew: {}
                """.trimIndent(),
            )
        val intents = harness.ticks(60)
        assertEquals(emptyList<String>(), harness.warnings)
        assertEquals(3, sound(intents).size)
    }

    @Test
    @Tag("R-BHV-05")
    fun `a state entered again has a new entry tick, so a host can restart its goal`() {
        val harness =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: patrol
                    states:
                      patrol:
                        goal: wander
                        transitions:
                          - on: goal_done -> patrol
                """.trimIndent(),
            )
        harness.ticks(5)
        val first = harness.runtime.entryTicks("activity").getValue("activity/patrol")
        harness.tick(BehaviorEvent("goal_done"))
        val second = harness.runtime.entryTicks("activity").getValue("activity/patrol")
        assertEquals(true, second > first, "entered at $first, then at $second")
        harness.ticks(5)
        assertEquals(second, harness.runtime.entryTicks("activity").getValue("activity/patrol"))
    }

    @Test
    @Tag("R-BHV-07")
    fun `chance of an after transition is rolled once, not every tick`() {
        assertEquals(
            emptyList<Long>(),
            movedAway("a: { transitions: [ { after: 1s, to: b, chance: 0.000001 } ] }\nb: {}"),
        )
        // A roll that is repeated every tick would move almost every animal.
        val moved = movedAway("a: { transitions: [ { after: 1s, to: b, chance: 0.05 } ] }\nb: {}")
        assertEquals(true, moved.size < 8, "moved: $moved")
    }

    @Test
    @Tag("R-BHV-07")
    fun `chance of a done transition is rolled once`() {
        val moved =
            movedAway(
                "a: { transitions: [ { on: done, to: b, chance: 0.05 } ], states: { end: { final: true } } }\nb: {}",
            )
        assertEquals(true, moved.size < 8, "moved: $moved")
    }

    @Test
    @Tag("R-BHV-07")
    fun `a refused time transition of a region stays refused until a move`() {
        val harness =
            RuntimeHarness(
                """
                regions:
                  activity:
                    states:
                      a: { on: petted -> c }
                      b: {}
                      c: { on: petted -> a }
                    transitions:
                      - { after: 1s, to: b, chance: 0.000001 }
                """.trimIndent(),
            )
        harness.ticks(40)
        assertEquals("activity/a", harness.path())
        harness.tick(BehaviorEvent("petted"))
        harness.ticks(40)
        assertEquals("activity/c", harness.path())
    }

    @Test
    @Tag("R-BHV-21")
    fun `a refused time transition is not rolled again after a restart`() {
        val text =
            """
            regions:
              activity:
                states:
                  a: { transitions: [ { after: 1s, to: b, chance: 0.000001 } ] }
                  b: {}
            """.trimIndent()
        val first = RuntimeHarness(text)
        first.ticks(40)
        val second = RuntimeHarness(text, snapshot = first.runtime.snapshot())
        second.ticks(200)
        assertEquals("activity/a", second.path())
        assertEquals(emptyList<String>(), second.warnings)
    }

    @Test
    @Tag("R-BHV-10")
    fun `timeout of a composite state with a child leaves the whole state`() {
        val harness =
            RuntimeHarness(
                """
                regions:
                  activity:
                    states:
                      rest:
                        max_time: 1s
                        transitions:
                          - { on: timeout, to: walk, if: "!night" }
                        states:
                          chew: {}
                      walk: {}
                """.trimIndent(),
            )
        harness.values["night"] = true
        harness.ticks(25)
        // The guard fails, so the state is entered again.
        assertEquals("activity/rest/chew", harness.path())
        harness.values["night"] = false
        harness.ticks(25)
        assertEquals("activity/walk", harness.path())
        assertEquals(emptyList<String>(), harness.warnings)
    }

    private fun movedAway(states: String): List<Long> =
        (1L..40L).filter { seed ->
            val header = listOf("regions:", "  activity:", "    states:").joinToString(System.lineSeparator())
            val text = header + System.lineSeparator() + states.prependIndent("      ")
            val harness = RuntimeHarness(text, seed)
            harness.ticks(200)
            harness.path() == "activity/b"
        }

    @Test
    @Tag("R-BHV-06")
    fun `a condition counts again after its state was left`() {
        val harness =
            RuntimeHarness(
                """
                regions:
                  activity:
                    states:
                      idle: { when: night -> sleep }
                      sleep: { on: damaged -> idle }
                """.trimIndent(),
            )
        harness.values["night"] = true
        harness.tick()
        assertEquals("activity/sleep", harness.path())
        harness.tick(BehaviorEvent("damaged"))
        harness.tick()
        assertEquals("activity/sleep", harness.path())
    }

    @Test
    @Tag("R-BHV-17")
    fun `two conditions that are true together do not spin within one tick`() {
        val harness =
            RuntimeHarness(
                """
                regions:
                  activity:
                    states:
                      a: { when: night -> b }
                      b: { when: night -> a }
                """.trimIndent(),
            )
        harness.values["night"] = true
        harness.ticks(5)
        assertEquals(emptyList<String>(), harness.warnings)
    }

    @Test
    @Tag("R-BHV-12")
    fun `choose of a composite state picks among its children and keeps the active one`() {
        val harness =
            RuntimeHarness(
                """
                regions:
                  activity:
                    states:
                      rest:
                        initial: chew
                        choose:
                          noise: 0
                          every: 1t
                          options:
                            - chew: 0.5
                            - doze: need(hunger)
                        states:
                          chew: { on_enter: ["sound{s=chew}"] }
                          doze: {}
                """.trimIndent(),
            )
        harness.values["need(hunger)"] = 0.9
        harness.tick()
        assertEquals("activity/rest/doze", harness.path())
        // Inertia of the active child outweighs a slightly better one.
        harness.values["need(hunger)"] = 0.4
        harness.ticks(3)
        assertEquals("activity/rest/doze", harness.path())
    }

    @Test
    @Tag("R-BHV-13")
    fun `entering a state with choose picks at once and does not wait for choose every`() {
        val harness =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        choose:
                          noise: 0
                          options:
                            - follow: 0.2
                            - rest: 0.9 ?night
                      follow: {}
                      rest: {}
                """.trimIndent(),
            )
        harness.values["night"] = false
        harness.tick()
        assertEquals("activity/follow", harness.path())

        // What `/ma behavior set activity idle` does: the entry makes the choice due, and the best option is taken
        // within the same tick rather than after `choose.every` (Q-210 asks whether a manual set should wait).
        harness.values["night"] = true
        harness.runtime.goto("activity", "idle")
        harness.tick()
        assertEquals("activity/rest", harness.path())
    }

    @Test
    @Tag("R-BHV-16")
    fun `an expired variable goes back to its initial value`() {
        val harness =
            RuntimeHarness(
                """
                vars: { alert: { type: int, initial: 0, ttl: 3t } }
                regions:
                  activity:
                    states:
                      idle: {}
                """.trimIndent(),
            )
        harness.runtime.setVar("alert", 5)
        harness.ticks(5)
        assertEquals(0L, (harness.runtime.varValue("alert") as Number).toLong())
    }

    @Test
    @Tag("R-SIM-01")
    fun `a tick that skips the conditions still takes the events`() {
        val harness =
            RuntimeHarness(
                """
                regions:
                  activity:
                    states:
                      idle:
                        transitions:
                          - when: night -> sleep
                          - on: damaged -> hurt
                      sleep: {}
                      hurt: {}
                """.trimIndent(),
            )
        harness.values["night"] = true
        harness.clock.advanceTicks(1)
        harness.runtime.tick(checkConditions = false)
        assertEquals("activity/idle", harness.path())

        harness.runtime.tick(listOf(BehaviorEvent("damaged")), checkConditions = false)
        assertEquals("activity/hurt", harness.path())
    }

    @Test
    @Tag("R-SIM-01")
    fun `a tick that takes the conditions fires the when transition as usual`() {
        val harness =
            RuntimeHarness(
                """
                regions:
                  activity:
                    states:
                      idle: { when: night -> sleep }
                      sleep: {}
                """.trimIndent(),
            )
        harness.values["night"] = true
        harness.tick()
        assertEquals("activity/sleep", harness.path())
    }
}
