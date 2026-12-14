package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.testkit.SimWorld
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration

private fun shape(intent: Intent): String =
    when (intent) {
        is Intent.Action -> "action:${intent.call.name}" + (intent.call.args["s"]?.let { ":$it" } ?: "")
        is Intent.Animation -> "animation:${intent.name}"
    }

@Suppress("LargeClass")
class BehaviorRuntimeTest {
    @Test
    @Tag("R-BHV-04")
    fun `the initial state is the initial leaf of the region`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle: {}
                """.trimIndent(),
            )
        assertEquals("activity/idle", test.path())
        assertEquals(listOf("idle"), test.runtime.activeStates("activity").map { it.name })
    }

    @Test
    @Tag("R-BHV-05")
    fun `exit, do and enter run in the order of the rule`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        animation: anim_a
                        exit_anim: leave_a
                        on_exit:
                          - sound{s=exit}
                        transitions:
                          - on: petted -> b
                            do:
                              - sound{s=move}
                      b:
                        animation: anim_b
                        enter_anim: enter_b
                        on_enter:
                          - sound{s=enter}
                        after: 1s -> a
                """.trimIndent(),
            )
        val intents = test.tick(BehaviorEvent("petted"))
        assertEquals(
            listOf(
                "action:sound:exit",
                "animation:leave_a",
                "action:sound:move",
                "action:sound:enter",
                "animation:enter_b",
                "animation:anim_b",
            ),
            intents.map(::shape),
        )
        assertEquals("activity/b", test.path())
    }

    @Test
    @Tag("R-BHV-06")
    fun `an event fires a transition once per region and tick`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        transitions:
                          - on: petted -> b
                      b:
                        transitions:
                          - on: petted -> a
                """.trimIndent(),
            )
        test.tick(BehaviorEvent("petted"))
        assertEquals("activity/b", test.path())
        test.tick()
        assertEquals("activity/b", test.path())
    }

    @Test
    @Tag("R-BHV-06")
    fun `when fires on a rising edge and again after its state was left`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        transitions:
                          - when: flag -> b
                      b:
                        after: 1t -> a
                """.trimIndent(),
            )
        test.tick()
        assertEquals("activity/a", test.path())
        test.values["flag"] = true
        test.tick()
        assertEquals("activity/b", test.path())
        // `b` goes back by time, and `a` sees its condition anew, so the same tick returns to `b`.
        test.tick()
        assertEquals("activity/b", test.path())
        test.values["flag"] = false
        test.tick()
        assertEquals("activity/a", test.path())
        test.tick()
        assertEquals("activity/a", test.path())
        test.values["flag"] = true
        test.tick()
        assertEquals("activity/b", test.path())
    }

    @Test
    @Tag("R-BHV-06")
    fun `after counts the time in the state`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        after: 3t -> b
                      b:
                        after: 2t -> a
                """.trimIndent(),
            )
        test.ticks(2)
        assertEquals("activity/a", test.path())
        test.tick()
        assertEquals("activity/b", test.path())
        test.tick()
        assertEquals("activity/b", test.path())
        test.tick()
        assertEquals("activity/a", test.path())
    }

    @Test
    @Tag("R-BHV-10")
    fun `max_time leaves through timeout or to the initial of the parent`() {
        val withTimeout =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        transitions:
                          - on: petted -> work
                      work:
                        max_time: 5t
                        initial: step
                        states:
                          step:
                            after: 100t -> ^idle
                        transitions:
                          - on: timeout -> ^idle
                            do:
                              - sound{s=timeout}
                """.trimIndent(),
            )
        withTimeout.tick(BehaviorEvent("petted"))
        assertEquals("activity/work/step", withTimeout.path())
        withTimeout.ticks(4)
        assertEquals("activity/work/step", withTimeout.path())
        val intents = withTimeout.tick()
        assertEquals("activity/idle", withTimeout.path())
        assertEquals(listOf("timeout"), sound(intents))

        val withoutTimeout =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        transitions:
                          - on: petted -> work
                      work:
                        max_time: 3t
                        initial: step
                        states:
                          step:
                            after: 100t -> ^idle
                """.trimIndent(),
            )
        withoutTimeout.tick(BehaviorEvent("petted"))
        withoutTimeout.ticks(2)
        assertEquals("activity/work/step", withoutTimeout.path())
        withoutTimeout.tick()
        assertEquals("activity/idle", withoutTimeout.path())
    }

    @Test
    @Tag("R-BHV-10")
    fun `min_time blocks an exit but a force interrupt does not`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        min_time: 5t
                        after: 1t -> b
                        interrupts:
                          - on: petted -> c
                            priority: 100
                          - on: damaged -> b
                            priority: 50
                      b:
                        after: 100t -> a
                      c:
                        after: 100t -> a
                """.trimIndent(),
            )
        test.tick(BehaviorEvent("damaged"))
        assertEquals("activity/a", test.path())
        test.tick(BehaviorEvent("petted"))
        assertEquals("activity/c", test.path())

        val patient =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        min_time: 5t
                        after: 1t -> b
                      b:
                        after: 100t -> a
                """.trimIndent(),
            )
        patient.ticks(4)
        assertEquals("activity/a", patient.path())
        patient.tick()
        assertEquals("activity/b", patient.path())
    }

    @Test
    @Tag("R-BHV-10")
    fun `cooldown blocks a repeated entry`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        cooldown: 5t
                        after: 1t -> b
                      b:
                        after: 1t -> a
                """.trimIndent(),
            )
        test.tick()
        assertEquals("activity/b", test.path())
        test.ticks(4)
        assertEquals("activity/b", test.path())
        test.tick()
        assertEquals("activity/a", test.path())
    }

    @Test
    @Tag("R-BHV-11")
    fun `history restores the remembered path of a composite`() {
        fun behavior(history: String) =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: rest
                    states:
                      rest:
                        history: $history
                        initial: one
                        states:
                          one:
                            initial: p
                            states:
                              p:
                                after: 1t -> q
                              q:
                                after: 100t -> p
                        transitions:
                          - on: petted -> ^flee
                      flee:
                        after: 5t -> ^rest
                """.trimIndent(),
            )
        val deep = behavior("deep")
        deep.tick()
        assertEquals("activity/rest/one/q", deep.path())
        deep.tick(BehaviorEvent("petted"))
        assertEquals("activity/flee", deep.path())
        deep.ticks(5)
        assertEquals("activity/rest/one/q", deep.path())

        val shallow = behavior("shallow")
        shallow.tick()
        assertEquals("activity/rest/one/q", shallow.path())
        shallow.tick(BehaviorEvent("petted"))
        shallow.ticks(5)
        assertEquals("activity/rest/one/p", shallow.path())
    }

    @Test
    @Tag("R-BHV-12")
    fun `choose takes the best option above the threshold`() {
        val test =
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
                            - graze: need(hunger)
                            - rest: 0.1
                      graze:
                        after: 100t -> idle
                      rest:
                        after: 100t -> idle
                """.trimIndent(),
            )
        test.values["need(hunger)"] = 0.8
        test.tick()
        assertEquals("activity/graze", test.path())
    }

    @Test
    @Tag("R-BHV-12")
    fun `two chooses in two regions keep their scores`() {
        val test =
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
                            - graze: 0.8
                      graze:
                        after: 100t -> idle
                  mood:
                    initial: calm
                    states:
                      calm:
                        choose:
                          noise: 0
                          options:
                            - alert: 0.7
                      alert:
                        after: 100t -> calm
                """.trimIndent(),
            )
        test.tick()
        assertEquals(0.8, test.runtime.chooseScores()["activity/graze"])
        assertEquals(0.7, test.runtime.chooseScores()["mood/alert"])
    }

    @Test
    @Tag("R-BHV-12")
    fun `choose stays when every option is below the threshold or on cooldown`() {
        val test =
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
                            - graze: 0.01
                            - rest: 0.01
                      graze:
                        after: 100t -> idle
                      rest:
                        after: 100t -> idle
                """.trimIndent(),
            )
        test.ticks(5)
        assertEquals("activity/idle", test.path())
    }

    @Test
    @Tag("R-BHV-12")
    fun `choose adds inertia to the current option`() {
        fun behavior(inertia: String) =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        choose:
                          inertia: $inertia
                          noise: 0
                          options:
                            - idle: 0.2
                            - graze: 0.3
                      graze:
                        after: 100t -> idle
                """.trimIndent(),
            )
        val withInertia = behavior("0.15")
        withInertia.ticks(5)
        assertEquals("activity/idle", withInertia.path())
        val without = behavior("0")
        without.ticks(2)
        assertEquals("activity/graze", without.path())
    }

    @Test
    @Tag("R-BHV-13")
    fun `choose runs again every and at once on a need event`() {
        val slow =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        choose:
                          every: 100t
                          noise: 0
                          options:
                            - graze: need(hunger)
                      graze:
                        after: 1000t -> idle
                """.trimIndent(),
            )
        slow.values["need(hunger)"] = 0.01
        slow.tick()
        assertEquals("activity/idle", slow.path())
        slow.values["need(hunger)"] = 0.9
        slow.ticks(10)
        assertEquals("activity/idle", slow.path())
        slow.tick(BehaviorEvent("need_low", mapOf("need" to "hunger")))
        assertEquals("activity/graze", slow.path())

        val periodic =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        choose:
                          every: 5t
                          noise: 0
                          options:
                            - graze: need(hunger)
                      graze:
                        after: 1000t -> idle
                """.trimIndent(),
            )
        periodic.values["need(hunger)"] = 0.01
        periodic.tick()
        periodic.values["need(hunger)"] = 0.9
        periodic.ticks(4)
        assertEquals("activity/idle", periodic.path())
        periodic.tick()
        assertEquals("activity/graze", periodic.path())
    }

    @Test
    @Tag("R-BHV-06")
    fun `done fires when the nested automaton reaches a final state`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: work
                    states:
                      work:
                        initial: step
                        states:
                          step:
                            final: true
                        transitions:
                          - on: done -> idle
                      idle:
                        after: 100t -> work
                """.trimIndent(),
            )
        assertEquals("activity/work/step", test.path())
        test.tick()
        assertEquals("activity/idle", test.path())
    }

    @Test
    @Tag("R-BHV-07")
    fun `a false guard and a failed chance pass the event to the next transition`() {
        fun behavior() =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        transitions:
                          - on: petted -> b
                            if: flag
                            chance: 0
                          - on: petted -> c
                            chance: 1
                      b:
                        after: 100t -> a
                      c:
                        after: 100t -> a
                """.trimIndent(),
            )
        val guarded = behavior()
        guarded.values["flag"] = false
        guarded.tick(BehaviorEvent("petted"))
        assertEquals("activity/c", guarded.path())

        val unlucky = behavior()
        unlucky.values["flag"] = true
        unlucky.tick(BehaviorEvent("petted"))
        assertEquals("activity/c", unlucky.path())
    }

    @Test
    @Tag("R-BHV-16")
    fun `variables decay to zero and ttl brings the initial value back`() {
        val test =
            RuntimeHarness(
                """
                vars:
                  alertness: { type: double, initial: 0.9, decay: 1/s }
                  hunger: { type: int, initial: 5, decay: 10/s }
                  note: { type: string, initial: hi, ttl: 3t }
                  calm: { type: bool, initial: true }
                  below: { type: double, initial: -0.5, decay: 1/s }
                  debt: { type: int, initial: -3, decay: 10/s }
                  zero: { type: double, initial: 0, decay: 1/s }
                  empty: { type: int, initial: 0, decay: 10/s }
                  frozen: { type: double, initial: 1, decay: 0/s }
                  home: { type: location, initial: "world:1,2,3" }
                  prey_id: { type: entity, initial: "abc" }
                  wait: { type: duration, initial: 5s }
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        after: 1000t -> idle
                    transitions:
                      - when: var(alertness) < 0.8 -> idle
                """.trimIndent(),
            )
        assertEquals(0.9, test.runtime.varValue("alertness"))
        test.tick()
        assertEquals(0.85, test.runtime.varValue("alertness"))
        test.ticks(2)
        assertEquals(0.75, (test.runtime.varValue("alertness") as Double), 1e-9)
        assertEquals(4L, test.runtime.varValue("hunger"))
        assertEquals(-0.35, (test.runtime.varValue("below") as Double), 1e-9)
        assertEquals(-2L, test.runtime.varValue("debt"))
        assertEquals(0.0, test.runtime.varValue("zero"))
        assertEquals(0L, test.runtime.varValue("empty"))
        assertEquals(1.0, test.runtime.varValue("frozen"))
        assertEquals(Ticks(100), test.runtime.varValue("wait"))
        assertEquals("world:1,2,3", test.runtime.varValue("home"))
        assertEquals("abc", test.runtime.varValue("prey_id"))
        assertEquals("hi", test.runtime.varValue("note"))
        test.runtime.setVar("note", "bye")
        assertEquals("bye", test.runtime.varValue("note"))
        test.tick()
        assertEquals("bye", test.runtime.varValue("note"))
        test.ticks(2)
        assertEquals("hi", test.runtime.varValue("note"))
        test.runtime.setVar("hunger", "text")
        assertEquals(2L, test.runtime.varValue("hunger"))
        assertTrue(test.warnings.any { "not String" in it }, test.warnings.toString())
        test.runtime.setVar("nope", 1)
        assertTrue(test.warnings.any { "there is no variable" in it }, test.warnings.toString())
        test.runtime.setVar("calm", 1)
        test.runtime.setVar("note", 1)
        test.runtime.setVar("wait", "x")
        test.runtime.setVar("home", 1)
        test.runtime.setVar("prey_id", 1)
        assertTrue(test.warnings.count { "is " in it && ", not " in it } >= 5, test.warnings.toString())
    }

    @Test
    @Tag("R-BHV-16")
    fun `an int variable decays by its fraction`() {
        val test =
            RuntimeHarness(
                """
                vars:
                  units: { type: int, initial: 3, decay: 10/s }
                regions:
                  activity:
                    initial: idle
                    states:
                      idle: {}
                """.trimIndent(),
            )
        test.tick()
        assertEquals(3L, test.runtime.varValue("units"))
        test.tick()
        assertEquals(2L, test.runtime.varValue("units"))
    }

    @Test
    @Tag("R-BHV-14")
    fun `a signal without a targeter reaches the other regions in the same tick`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        transitions:
                          - on: petted -> busy
                            do:
                              - signal{name=panic}
                      busy:
                        after: 100t -> idle
                  mood:
                    initial: calm
                    states:
                      calm: {}
                      panic: {}
                    transitions:
                      - on: signal:panic -> panic
                """.trimIndent(),
            )
        val intents = test.tick(BehaviorEvent("petted"))
        assertEquals("activity/busy", test.path())
        assertEquals("mood/panic", test.path("mood"))
        assertTrue(intents.none { it is Intent.Action && it.call.name == "signal" })
    }

    @Test
    @Tag("R-BHV-15")
    fun `a signal to other animals leaves as an intent for the host`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        transitions:
                          - on: petted -> busy
                            do:
                              - signal{name=danger} @herd{r=10}
                      busy:
                        after: 100t -> idle
                """.trimIndent(),
            )
        val intents = test.tick(BehaviorEvent("petted"))
        val signal =
            intents
                .filterIsInstance<Intent.Action>()
                .single { it.call.name == "signal" }
        assertEquals("herd", signal.targeter?.name)
        assertEquals("danger", signal.call.args["name"])
    }

    @Test
    @Tag("R-BHV-15")
    fun `a herd signal reaches the others on the next tick and not the sender`() {
        val sender =
            """
            regions:
              activity:
                initial: idle
                states:
                  idle:
                    transitions:
                      - on: petted -> busy
                        do:
                          - signal{name=danger} @herd{r=10}
                  busy:
                    after: 100t -> idle
            """.trimIndent()
        val receiver =
            """
            regions:
              activity:
                initial: idle
                states:
                  idle:
                    transitions:
                      - on: signal:danger -> alert
                  alert:
                    after: 100t -> idle
            """.trimIndent()
        val world = SimWorld(seed = 4)
        world.add("a", runtimeBehavior(sender))
        world.add("b", runtimeBehavior(receiver))
        world.add("c", runtimeBehavior(receiver))
        world.tick(mapOf("a" to listOf(BehaviorEvent("petted"))))
        assertEquals("activity/idle", world.animal("b").runtime.activePath("activity"))
        assertEquals("activity/idle", world.animal("c").runtime.activePath("activity"))
        world.tick()
        assertEquals("activity/alert", world.animal("b").runtime.activePath("activity"))
        assertEquals("activity/alert", world.animal("c").runtime.activePath("activity"))
        assertEquals("activity/busy", world.animal("a").runtime.activePath("activity"))
    }

    @Test
    fun `idle variants do not replace the loop of the state`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: start
                    states:
                      start:
                        transitions:
                          - on: petted -> idle
                      idle:
                        animation: idle
                idle_variants: [first, second]
                """.trimIndent(),
            )
        assertEquals(listOf("idle"), animations(test.tick(BehaviorEvent("petted"))))
    }

    @Test
    @Tag("R-BHV-17")
    fun `a choose loop stops the region and writes the path`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        choose:
                          noise: 0
                          options:
                            - b: 1
                      b:
                        choose:
                          noise: 0
                          options:
                            - a: 1
                """.trimIndent(),
            )
        assertTimeoutPreemptively(Duration.ofSeconds(5)) {
            test.tick()
            test.tick()
        }
        assertTrue(test.warnings.any { "stopped until the next tick" in it }, test.warnings.toString())
    }

    @Test
    @Tag("R-BHV-17")
    fun `only one time transition runs in a region per tick`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        after: 0 -> b
                      b:
                        after: 0 -> c
                      c:
                        after: 100t -> a
                """.trimIndent(),
            )
        test.tick()
        assertEquals("activity/b", test.path())
        test.tick()
        assertEquals("activity/c", test.path())
    }

    @Test
    @Tag("R-BHV-06")
    fun `on_tick and a delayed action follow the clock`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        on_tick{every=2t}:
                          - sound{s=tick}
                        transitions:
                          - on: petted -> b
                            do:
                              - sound{s=later} ~3t
                      b:
                        after: 100t -> a
                """.trimIndent(),
            )
        assertEquals(emptyList<String>(), sound(test.tick()))
        assertEquals(listOf("tick"), sound(test.tick()))
        assertEquals(emptyList<String>(), sound(test.tick(BehaviorEvent("petted"))))
        assertEquals(emptyList<String>(), sound(test.tick()))
        assertEquals(emptyList<String>(), sound(test.tick()))
        assertEquals(listOf("later"), sound(test.tick()))
    }

    @Test
    fun `a global trigger runs after the transitions of its event`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        transitions:
                          - on: petted -> b
                      b:
                        after: 100t -> a
                triggers:
                  - on: petted
                    if: brave
                    do:
                      - sound{s=react}
                """.trimIndent(),
            )
        test.values["brave"] = true
        assertEquals(listOf("react"), sound(test.tick(BehaviorEvent("petted"))))
        assertEquals("activity/b", test.path())
    }

    @Test
    fun `state words of an expression are the top state of their region`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: rest
                    states:
                      rest:
                        tags: ['#resting']
                        initial: chew
                        states:
                          chew:
                            after: 100t -> chew
                        transitions:
                          - on: petted -> ^idle
                      idle:
                        after: 100t -> rest
                    transitions:
                      - when: activity in [idle, rest] & mood = calm & posture = stand & state_time > 0 & has_tag(resting) -> idle
                  mood:
                    initial: calm
                    states:
                      calm: {}
                  posture:
                    initial: stand
                    states:
                      stand: {}
                """.trimIndent(),
            )
        test.tick()
        // The first transition wins: activity is rest, mood calm, posture stand, state_time > 0.
        assertEquals("activity/idle", test.path())
        assertEquals("mood/calm", test.path("mood"))
        assertEquals("posture/stand", test.path("posture"))
    }
}
