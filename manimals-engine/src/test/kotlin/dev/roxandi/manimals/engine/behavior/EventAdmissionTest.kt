package dev.roxandi.manimals.engine.behavior

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-BHV-06")
class EventAdmissionTest {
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
