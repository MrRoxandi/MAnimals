package dev.roxandi.manimals.engine.behavior

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class BehaviorRuntimeCoverageTest {
    @Test
    @Tag("R-BHV-10")
    fun `max_time uses a guarded timeout and the initial of a nested parent`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        transitions:
                          - on: petted -> work
                          - on: mount -> nest
                      work:
                        max_time: 5t
                        initial: step
                        states:
                          step:
                            after: 100t -> ^idle
                        transitions:
                          - when: flag -> ^idle
                          - on: timeout -> ^idle ?flag
                      nest:
                        initial: other
                        states:
                          other:
                            transitions:
                              - on: petted -> deep
                          deep:
                            max_time: 2t
                            after: 100t -> deep
                """.trimIndent(),
            )
        test.tick(BehaviorEvent("petted"))
        test.ticks(4)
        assertTrue(test.path()!!.startsWith("activity/work"), test.path())
        test.tick()
        assertEquals("activity/idle", test.path())

        test.tick(BehaviorEvent("petted"))
        test.values["flag"] = true
        test.ticks(4)
        test.tick()
        assertEquals("activity/idle", test.path())

        test.tick(BehaviorEvent("mount"))
        assertEquals("activity/nest/other", test.path())
        test.tick(BehaviorEvent("petted"))
        assertEquals("activity/nest/deep", test.path())
        test.ticks(2)
        assertEquals("activity/nest/other", test.path())
    }

    @Test
    @Tag("R-BHV-10")
    fun `min_time does not block a move inside the state`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: rest
                    states:
                      rest:
                        min_time: 10t
                        initial: chew
                        states:
                          chew:
                            after: 1t -> doze
                          doze: {}
                        transitions:
                          - on: damaged -> rest
                """.trimIndent(),
            )
        test.tick(BehaviorEvent("damaged"))
        assertEquals("activity/rest/chew", test.path())
        test.tick()
        assertEquals("activity/rest/doze", test.path())
    }

    @Test
    @Tag("R-BHV-11")
    fun `history works from an explicit target, from a leaf and on the way back`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: leaf
                    states:
                      leaf:
                        history: shallow
                        after: 1t -> rest
                      rest:
                        history: shallow
                        initial: chew
                        states:
                          chew:
                            transitions:
                              - on: damaged -> @history
                          doze: {}
                        transitions:
                          - on: petted -> ^flee
                      flee:
                        after: 2t -> ^rest
                """.trimIndent(),
            )
        test.tick()
        assertEquals("activity/rest/chew", test.path())
        test.tick(BehaviorEvent("damaged"))
        assertEquals("activity/rest/chew", test.path())
        test.tick(BehaviorEvent("petted"))
        assertEquals("activity/flee", test.path())
        test.ticks(2)
        assertEquals("activity/rest/chew", test.path())
    }

    @Test
    @Tag("R-BHV-17")
    fun `a signal that keeps sending itself is dropped after the passes`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        transitions:
                          - on: signal:x -> a
                            do:
                              - signal{name=x}
                """.trimIndent(),
            )
        test.tick(BehaviorEvent("signal", mapOf("name" to "x")))
        assertTrue(test.warnings.any { "did not settle" in it }, test.warnings.toString())
    }

    @Test
    @Tag("R-BHV-12")
    fun `choose skips a broken score, a false condition and a low option`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        choose:
                          every: 1t
                          options:
                            - low: var(nope)
                            - low: 0.1 ?!flag
                            - idle: 0.2
                            - low: 0.01
                      low:
                        after: 100t -> idle
                """.trimIndent(),
            )
        test.values["flag"] = true
        test.ticks(3)
        assertEquals("activity/idle", test.path())
    }

    @Test
    @Tag("R-BHV-07")
    fun `a delayed action checks its condition and a reaction its guard`() {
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
                            do:
                              - sound{s=no} ?!flag ~2t
                              - sound{s=yes} ?flag ~2t
                              - sound{s=now} ?!flag
                      b:
                        after: 100t -> a
                triggers:
                  - on: petted
                    do:
                      - sound{s=always}
                  - on: petted
                    if: flag
                    do:
                      - sound{s=maybe}
                """.trimIndent(),
            )
        val brave = behavior()
        brave.values["flag"] = true
        assertEquals(listOf("always", "maybe"), sound(brave.tick(BehaviorEvent("petted"))))
        assertEquals(emptyList<String>(), sound(brave.tick()))
        assertEquals(listOf("yes"), sound(brave.tick()))

        val shy = behavior()
        shy.values["flag"] = false
        assertEquals(listOf("now", "always"), sound(shy.tick(BehaviorEvent("petted"))))
        assertEquals(emptyList<String>(), sound(shy.tick()))
        assertEquals(listOf("no"), sound(shy.tick()))
    }

    @Test
    @Tag("R-BHV-06")
    fun `event arguments are matched by name and by number`() {
        fun behavior() =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: a
                    states:
                      a:
                        transitions:
                          - on: damaged{by=player} -> b
                          - on: emotion_above{value=0.5} -> c
                          - on: damaged -> idle
                      b:
                        after: 100t -> a
                      c:
                        after: 100t -> a
                      idle:
                        after: 100t -> a
                """.trimIndent(),
            )
        val byName = behavior()
        byName.tick(BehaviorEvent("damaged"))
        assertEquals("activity/idle", byName.path())

        val byNumber = behavior()
        byNumber.tick(BehaviorEvent("emotion_above", mapOf("value" to "0.5")))
        assertEquals("activity/a", byNumber.path())
        byNumber.tick(BehaviorEvent("emotion_above", mapOf("value" to 0.6)))
        assertEquals("activity/a", byNumber.path())
        byNumber.tick(BehaviorEvent("emotion_above", mapOf("value" to 0.5)))
        assertEquals("activity/c", byNumber.path())
    }

    @Test
    fun `a missing region and a missing tag are false, not an exception`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  mood:
                    initial: calm
                    states:
                      calm: {}
                      fear: {}
                    transitions:
                      - when: activity = nothing -> fear
                      - when: has_tag(nope) -> fear
                      - when: mood = calm & state_time >= 0 -> fear
                """.trimIndent(),
            )
        test.tick()
        assertEquals("mood/fear", test.path("mood"))
        assertNull(test.runtime.activePath("nowhere"))
        assertEquals(emptyList<State>(), test.runtime.activeStates("nowhere"))
        assertNull(test.runtime.varValue("nowhere"))
    }

    @Test
    @Tag("R-BHV-21")
    @Suppress("LongMethod")
    fun `a reload adds a region and a state to the path and keeps history`() {
        val first =
            """
            vars:
              fear_level: { type: double, initial: 0.5 }
              note: { type: string, initial: hi, ttl: 100t }
              fresh: { type: int, initial: 3 }
            regions:
              activity:
                initial: rest
                states:
                  rest:
                    history: deep
                    initial: chew
                    states:
                      chew:
                        after: 100t -> chew
                    transitions:
                      - on: petted -> flee
                  flee:
                    after: 3t -> ^rest
              mood:
                initial: calm
                states:
                  calm: {}
                  joy: {}
                transitions:
                  - on: petted -> joy
            """.trimIndent()
        val second =
            """
            vars:
              fear_level: { type: double, initial: 0.5 }
              note: { type: string, initial: hi, ttl: 200t }
              fresh: { type: int, initial: 3, ttl: 100t }
              extra: { type: bool, initial: true }
            regions:
              activity:
                initial: rest
                states:
                  rest:
                    history: deep
                    initial: middle
                    states:
                      middle:
                        initial: chew
                        states:
                          chew:
                            after: 100t -> chew
                    transitions:
                      - on: petted -> flee
                  flee:
                    after: 3t -> ^rest
              mood:
                initial: calm
                states:
                  calm: {}
                  joy: {}
                transitions:
                  - on: petted -> joy
              posture:
                initial: stand
                states:
                  stand: {}
                  lie: {}
            """.trimIndent()
        val test = RuntimeHarness(first)
        test.tick(BehaviorEvent("petted"))
        assertEquals("activity/flee", test.path())
        test.ticks(3)
        assertEquals("activity/rest/chew", test.path())

        test.runtime.rebind(runtimeBehavior(second))
        assertEquals("activity/rest/middle/chew", test.path())
        assertEquals("mood/joy", test.path("mood"))
        assertEquals("posture/stand", test.path("posture"))
        assertEquals(0.5, test.runtime.varValue("fear_level"))
        assertEquals("hi", test.runtime.varValue("note"))
        assertEquals(3L, test.runtime.varValue("fresh"))
        assertEquals(true, test.runtime.varValue("extra"))
        test.runtime.setVar("fresh", 7)
        assertEquals(7, test.runtime.varValue("fresh"))

        test.tick(BehaviorEvent("petted"))
        test.ticks(3)
        assertEquals("activity/rest/middle/chew", test.path())
    }

    @Test
    @Tag("R-BHV-21")
    fun `a snapshot restores history, clamps a negative age and skips an unknown condition`() {
        val text =
            """
            regions:
              activity:
                initial: rest
                states:
                  rest:
                    history: shallow
                    initial: doze
                    states:
                      chew:
                        after: 100t -> chew
                      doze: {}
                    on_tick{every=1t}:
                      - sound{s=tick}
                    transitions:
                      - on: petted -> flee
                  flee:
                    after: 2t -> ^rest
              mood:
                initial: calm
                states:
                  calm: {}
            """.trimIndent()
        val key = "activity/rest#t0"
        val snapshot =
            BehaviorSnapshot(
                "runtime",
                mapOf("activity" to listOf(NodeSnapshot("activity/flee", -5, emptyList(), emptyList()))),
                history = mapOf("activity/rest" to "activity/rest/chew", "mood/calm" to "mood/calm"),
                conditions = setOf(key, "activity/rest#t9"),
            )
        val test = RuntimeHarness(text, snapshot = snapshot)
        assertEquals("activity/flee", test.path())
        test.ticks(2)
        assertEquals("activity/rest/chew", test.path())

        val wrongRegion =
            BehaviorSnapshot(
                "runtime",
                mapOf("activity" to listOf(NodeSnapshot("mood/calm", 0))),
            )
        val fallback = RuntimeHarness(text, snapshot = wrongRegion)
        assertEquals("activity/rest/doze", fallback.path())
    }
}
