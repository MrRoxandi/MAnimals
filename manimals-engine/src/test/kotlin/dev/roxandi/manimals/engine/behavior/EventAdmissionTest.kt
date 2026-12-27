package dev.roxandi.manimals.engine.behavior

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-BHV-06")
class EventAdmissionTest {
    @Test
    @Tag("R-BHV-14")
    fun `the first region taking a tracked command consumes it but ordinary events broadcast`() {
        val graph =
            """
            regions:
              posture:
                initial: idle
                states:
                  idle:
                    transitions:
                      - on: command{name=sit} -> sitting
                        if: "true"
                  sitting: {}
              activity:
                initial: idle
                states:
                  idle:
                    transitions:
                      - on: command{name=sit} -> resting
                  resting: {}
            triggers:
              - on: command{name=sit}
                do:
                  - sound{s=extra}
            """.trimIndent()
        val sit = BehaviorEvent("command", mapOf("name" to "sit"))
        val first = RuntimeHarness(graph)
        val receipt = EventReceipt(sit)
        val intents = first.runtime.tick(listOf(sit), receipt = receipt)
        assertTrue(receipt.handled)
        assertEquals("posture/sitting", first.path("posture"))
        assertEquals("activity/idle", first.path())
        assertEquals(emptyList<String>(), sound(intents))

        val fallback = RuntimeHarness(graph.replace("true", "false"))
        fallback.runtime.tick(listOf(sit), receipt = EventReceipt(sit))
        assertEquals("posture/idle", fallback.path("posture"))
        assertEquals("activity/resting", fallback.path())

        val ordinary = RuntimeHarness(graph)
        assertEquals(listOf("extra"), sound(ordinary.tick(sit)))
        assertEquals("posture/sitting", ordinary.path("posture"))
        assertEquals("activity/resting", ordinary.path())

        val mixed = RuntimeHarness(graph)
        val separate = mixed.runtime.tick(listOf(sit, sit.copy()), receipt = EventReceipt(sit))
        assertEquals(listOf("extra"), sound(separate))
        assertEquals("activity/resting", mixed.path())
    }

    @Test
    fun `a skipped reaction falls through and a scheduled action consumes the tracked command`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle: {}
                triggers:
                  - on: command{name=sit}
                    do:
                      - chance: 0
                        do: ["sound{s=never}"]
                  - on: command{name=sit}
                    do:
                      - { mechanic: sound, s: later, delay: 1t }
                  - on: command{name=sit}
                    do: ["sound{s=extra}"]
                """.trimIndent(),
            )
        val receipt = EventReceipt(BehaviorEvent("command", mapOf("name" to "sit")))
        assertEquals(emptyList<String>(), sound(test.runtime.tick(listOf(receipt.event), receipt = receipt)))
        assertTrue(receipt.handled)
        assertEquals(listOf("later"), sound(test.tick()))
    }

    @Test
    fun `only matching active handlers admit events and execution follows guards`() {
        val test =
            RuntimeHarness(
                """
                regions:
                  activity:
                    initial: idle
                    states:
                      idle:
                        transitions:
                          - on: command{name=sit} -> sitting
                      sitting:
                        interrupts:
                          - on: command{name=stay} -> idle
                    interrupts:
                      - on: command{name=guard} -> sitting
                        chance: 0
                triggers:
                  - on: command{name=home}
                    do: []
                  - on: command{name=follow}
                    do:
                      - sound{s=whistle}
                  - on: signal{name=home}
                    do:
                      - sound{s=bell}
                """.trimIndent(),
            )

        fun command(name: String) = BehaviorEvent("command", mapOf("name" to name))

        fun run(name: String): Boolean {
            val receipt = EventReceipt(command(name))
            assertTrue(test.runtime.handles(receipt.event))
            test.runtime.tick(listOf(receipt.event), receipt = receipt)
            return receipt.handled
        }
        assertTrue(test.behavior.events().any { it.name == "command" && it.args["name"] == "home" })
        val handlers = test.behavior.events(includeEmptyReactions = false).filter { it.name == "command" }
        assertEquals(setOf("guard", "sit", "stay", "follow"), handlers.map { it.args["name"] }.toSet())
        assertFalse(test.runtime.handles(command("home")))
        assertFalse(test.runtime.handles(command("stay")))
        assertTrue(run("follow"))
        assertFalse(run("guard"))
        assertTrue(run("sit"))
        assertEquals("activity/sitting", test.path())
        assertFalse(test.runtime.handles(command("sit")))
        assertTrue(run("stay"))
        assertEquals("activity/idle", test.path())
    }
}
