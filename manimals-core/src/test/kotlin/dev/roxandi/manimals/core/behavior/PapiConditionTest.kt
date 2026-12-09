package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.PlaceholderProvider
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val PAPI =
    horse(
        """
        regions:
          activity:
            initial: idle
            states:
              idle:
                transitions:
                  - when: papi('%x%') = '12' -> flee
              flee:
                goal: flee{speed=1.5}
        """,
    )

/** A provider like the one of the PlaceholderAPI bridge, with a value of its own. */
private object Twelve : PlaceholderProvider {
    override val id: NamespacedId = NamespacedId.of("test")

    override fun replace(
        text: String,
        player: Player?,
    ): String = if (text == "%x%") "12" else text
}

class PapiConditionTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    @Test
    @Tag("R-EXP-02")
    fun `papi is the value of the provider of the bridge`() {
        val rig =
            BehaviorRig(
                mutableMapOf("species/horse.yml" to PAPI),
                plugins = { it == "PlaceholderAPI" },
                placeholders = { Twelve },
            ).also {
                rig = it
                val report = it.load()
                assertFalse(report.failed, report.diagnostics.toString())
            }
        val body = rig.spawn("horse")
        val brain = rig.behaviors.brain(body) ?: error("the animal has no behavior")
        assertEquals("12", brain.value("papi", listOf("%x%")))
        assertEquals("%y%", brain.value("papi", listOf("%y%")))
    }
}
