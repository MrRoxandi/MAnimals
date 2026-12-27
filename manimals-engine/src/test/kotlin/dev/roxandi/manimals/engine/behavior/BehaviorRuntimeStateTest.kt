package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.testkit.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val SNAPSHOT =
    """
    vars:
      vigilance: { type: double, initial: 0.6, decay: 1/s }
      note: { type: string, initial: hi, ttl: 100t }
    regions:
      activity:
        initial: idle
        states:
          idle:
            after: 2t -> rest
            on_tick{every=3t}:
              - sound{s=tick}
          rest:
            history: deep
            initial: chew
            states:
              chew:
                after: 5t -> doze
              doze:
                after: 50t -> chew
            transitions:
              - on: petted -> ^flee
          flee:
            after: 3t -> ^rest
    """.trimIndent()

private val RELOAD =
    """
    vars:
      vigilance: { type: double, initial: 0.6 }
      note: { type: string, initial: hi }
    regions:
      activity:
        initial: idle
        states:
          idle:
            transitions:
              - on: petted -> rest
          rest:
            history: deep
            initial: chew
            states:
              chew:
                after: 1t -> doze
              doze:
                after: 100t -> chew
          flee:
            after: 2t -> ^rest
        transitions:
          - on: mount -> flee
      mood:
        initial: calm
        states:
          calm: {}
          joy: {}
        transitions:
          - on: petted -> joy
    """.trimIndent()

class BehaviorRuntimeStateTest {
    @Test
    fun `a staged tick preserves pending inputs and timers without advancing the live variables`() {
        val test = RuntimeHarness(SNAPSHOT)
        val live = test.runtime
        live.goto("activity", "rest")
        val before = live.snapshot()
        test.clock.advanceTicks(1)
        val order = BehaviorEvent("command")
        val (staged, _) = live.stage(listOf(order), true, EventReceipt(order))
        assertEquals("activity/rest/chew", staged.activePath("activity"))
        assertEquals("activity/idle", live.activePath("activity"))
        assertEquals(before.vars["vigilance"]?.value, live.varValue("vigilance"))
        live.tick()
        assertEquals(live.snapshot(), staged.snapshot())
        test.clock.advanceTicks(5)
        staged.tick()
        assertEquals("activity/rest/doze", staged.activePath("activity"))
        assertEquals("activity/rest/chew", live.activePath("activity"))
    }

    @Test
    @Tag("R-BHV-21")
    fun `a removed history child falls back to the new initial state after reload`() {
        val test = RuntimeHarness(RELOAD)
        test.tick(BehaviorEvent("petted"))
        test.tick()
        test.tick(BehaviorEvent("mount"))
        assertEquals("activity/flee", test.path())
        test.runtime.rebind(runtimeBehavior(RELOAD.replace("doze", "sleep")))
        test.ticks(2)
        assertEquals("activity/rest/chew", test.path())
    }

    @Test
    @Tag("R-BHV-21")
    fun `a snapshot restores the same behavior`() {
        val original = RuntimeHarness(SNAPSHOT, seed = 3)
        original.ticks(5)
        assertEquals("activity/rest/chew", original.path())
        val snapshot = original.runtime.snapshot()
        assertEquals(2, snapshot.regions.getValue("activity").size)

        val copy = RuntimeHarness(SNAPSHOT, seed = 3, snapshot = snapshot)
        assertEquals(original.path(), copy.path())
        assertEquals(original.runtime.varValue("vigilance"), copy.runtime.varValue("vigilance"))

        for (step in 1..40) {
            val at = original.clock.tick + 1
            val events = if (at == 10L) arrayOf(BehaviorEvent("petted")) else emptyArray()
            val one = original.tick(*events)
            val two = copy.tick(*events)
            assertEquals(original.path(), copy.path(), "t=$at")
            assertEquals(original.runtime.varValue("vigilance"), copy.runtime.varValue("vigilance"), "t=$at")
            assertEquals(original.runtime.varValue("note"), copy.runtime.varValue("note"), "t=$at")
            assertEquals(sound(one), sound(two), "t=$at")
            assertEquals(animations(one), animations(two), "t=$at")
        }
    }

    @Test
    @Tag("R-BHV-21")
    fun `a reload keeps the path, history and variables that still exist`() {
        val test = RuntimeHarness(RELOAD)
        test.tick(BehaviorEvent("petted"))
        test.tick()
        assertEquals("activity/rest/doze", test.path())
        assertEquals("mood/joy", test.path("mood"))
        test.runtime.setVar("note", "kept")

        val same = runtimeBehavior(RELOAD)
        test.runtime.rebind(same)
        assertEquals("activity/rest/doze", test.path())
        assertEquals("mood/joy", test.path("mood"))
        assertEquals("kept", test.runtime.varValue("note"))

        test.tick(BehaviorEvent("mount"))
        assertEquals("activity/flee", test.path())
        test.ticks(2)
        assertEquals("activity/rest/doze", test.path())
    }

    @Test
    @Tag("R-BHV-21")
    fun `a reload starts a region at initial when its state is gone`() {
        val test = RuntimeHarness(RELOAD)
        test.tick(BehaviorEvent("petted"))
        test.tick()
        assertEquals("activity/rest/doze", test.path())

        val withoutRest =
            """
            vars:
              vigilance: { type: double, initial: 0.6 }
              note: { type: string, initial: hi }
            regions:
              activity:
                initial: idle
                states:
                  idle: {}
              mood:
                initial: calm
                states:
                  calm: {}
                  joy: {}
                transitions:
                  - on: petted -> joy
            """.trimIndent()
        test.runtime.rebind(runtimeBehavior(withoutRest))
        assertEquals("activity/idle", test.path())
        assertEquals("mood/joy", test.path("mood"))
        assertTrue(test.warnings.any { "the state activity/rest/doze is gone" in it }, test.warnings.toString())
    }

    @Test
    @Tag("R-BHV-21")
    fun `a reload resets a variable whose type changed and drops a missing one`() {
        val test = RuntimeHarness(RELOAD)
        test.runtime.setVar("vigilance", 0.2)
        test.runtime.setVar("note", "kept")
        val changed =
            RELOAD
                .replace(
                    "vigilance: { type: double, initial: 0.6 }",
                    "vigilance: { type: bool, initial: false }",
                ).replace("  note: { type: string, initial: hi }\n", "")
        test.runtime.rebind(runtimeBehavior(changed))
        assertEquals(false, test.runtime.varValue("vigilance"))
        assertEquals(null, test.runtime.varValue("note"))
    }

    @Test
    @Tag("R-BHV-21")
    fun `a broken snapshot falls back to initial with a warning`() {
        val behavior = runtimeBehavior(SNAPSHOT)

        fun restore(snapshot: BehaviorSnapshot) = RuntimeHarness(SNAPSHOT, snapshot = snapshot)

        val unknown =
            restore(BehaviorSnapshot("runtime", mapOf("activity" to listOf(NodeSnapshot("activity/nope", 0)))))
        assertEquals("activity/idle", unknown.path())
        assertTrue(unknown.warnings.any { "does not fit the graph" in it }, unknown.warnings.toString())

        val brokenChain =
            restore(
                BehaviorSnapshot(
                    "runtime",
                    mapOf("activity" to listOf(NodeSnapshot("activity/rest", 0), NodeSnapshot("activity/idle", 0))),
                ),
            )
        assertEquals("activity/idle", brokenChain.path())

        val leafFirst =
            restore(
                BehaviorSnapshot(
                    "runtime",
                    mapOf("activity" to listOf(NodeSnapshot("activity/rest/chew", 0))),
                ),
            )
        assertEquals("activity/idle", leafFirst.path())

        val compositeOnly =
            restore(
                BehaviorSnapshot(
                    "runtime",
                    mapOf("activity" to listOf(NodeSnapshot("activity/rest", 0))),
                ),
            )
        assertEquals("activity/rest/chew", compositeOnly.path())

        val empty = restore(BehaviorSnapshot("runtime", mapOf("activity" to emptyList())))
        assertEquals("activity/idle", empty.path())

        val foreignRegion =
            restore(BehaviorSnapshot("runtime", mapOf("nowhere" to listOf(NodeSnapshot("nowhere/x", 0)))))
        assertEquals("activity/idle", foreignRegion.path())
    }

    @Test
    @Tag("R-BHV-21")
    fun `a snapshot of another behavior and its stale extras do not stop the restore`() {
        val snapshot =
            BehaviorSnapshot(
                "other",
                mapOf(
                    "activity" to
                        listOf(NodeSnapshot("activity/rest", 3, listOf(2)), NodeSnapshot("activity/rest/chew", 3)),
                ),
                history = mapOf("activity/rest" to "activity/rest/nope"),
                vars =
                    mapOf(
                        "vigilance" to VarSnapshot("wrong"),
                        "note" to VarSnapshot("hi", -5),
                        "gone" to VarSnapshot(1L),
                    ),
                conditions = setOf("activity/idle#t0", "nowhere#t9"),
            )
        val test = RuntimeHarness(SNAPSHOT, snapshot = snapshot)
        assertEquals("activity/rest/chew", test.path(), test.warnings.toString())
        assertEquals(0.6, test.runtime.varValue("vigilance"))
        assertTrue(test.warnings.any { "the snapshot is of behavior other" in it }, test.warnings.toString())
    }

    @Test
    @Tag("R-BHV-16")
    fun `a snapshot keeps an expired variable empty`() {
        val text =
            """
            vars:
              note: { type: string, ttl: 2t }
            regions:
              activity:
                initial: idle
                states:
                  idle: {}
            """.trimIndent()
        val test = RuntimeHarness(text)
        test.ticks(2)
        assertNull(test.runtime.varValue("note"))
        val copy = RuntimeHarness(text, snapshot = test.runtime.snapshot())
        assertNull(copy.runtime.varValue("note"))
    }

    @Test
    @Tag("R-BHV-17")
    @Suppress("LongMethod")
    fun `in every tick a region has exactly one active leaf`() {
        val text =
            """
            regions:
              activity:
                initial: idle
                states:
                  idle:
                    transitions:
                      - on: petted -> graze
                      - on: damaged -> flee
                      - on: mount -> work
                  graze:
                    choose:
                      every: 2t
                      noise: 0
                      options:
                        - rest: need(hunger)
                        - idle: 0.1
                  rest:
                    history: shallow
                    initial: chew
                    states:
                      chew:
                        after: 2t -> doze
                      doze:
                        after: 3t -> chew
                    transitions:
                      - on: damaged -> flee
                  work:
                    max_time: 4t
                    initial: step
                    states:
                      step:
                        after: 100t -> ^idle
                  flee:
                    after: 3t -> ^idle
              mood:
                initial: calm
                states:
                  calm: {}
                  fear: {}
                transitions:
                  - on: damaged -> fear
                  - on: petted -> calm
            """.trimIndent()
        val test = RuntimeHarness(text, seed = 11)
        val random = SeededRandom(4)
        val events = listOf("petted", "damaged", "mount")
        repeat(500) {
            test.values["need(hunger)"] = random.nextDouble()
            val event = if (random.nextInt(events.size + 1) == 0) null else events[random.nextInt(events.size)]
            test.tick(*if (event == null) emptyArray() else arrayOf(BehaviorEvent(event)))
            listOf("activity", "mood").forEach { region ->
                val chain = test.runtime.activeStates(region)
                assertTrue(chain.isNotEmpty(), "region $region has no state at ${test.clock.tick}")
                assertTrue(
                    chain.last().children.isEmpty(),
                    "the last state of $region is not a leaf: ${chain.map { it.path }}",
                )
                chain.forEachIndexed { index, state ->
                    assertEquals(
                        if (index ==
                            0
                        ) {
                            null
                        } else {
                            chain[index - 1].path
                        },
                        state.parentPath,
                        "t=${test.clock.tick}",
                    )
                }
                assertNotNull(test.runtime.activePath(region))
            }
        }
    }
}
