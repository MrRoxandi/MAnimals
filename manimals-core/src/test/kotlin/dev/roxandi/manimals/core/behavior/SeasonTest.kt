package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.SeasonProvider
import dev.roxandi.manimals.api.providers.Seasons
import org.bukkit.Location
import org.bukkit.World
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

// R-EXP-02 and R-BRG-02: the words `season` and `temperature` of the bridge of RealisticSeasons.
private val WINTER =
    horse(
        """
        regions:
          activity:
            initial: idle
            states:
              idle:
                transitions:
                  - when: season = winter & temperature < 0 -> cold
              cold:
                goal: wander
        """,
    )

// R-BRG-02: the event of a season change names the season it came from and the season it came to.
private val CHANGE =
    horse(
        """
        regions:
          activity:
            initial: idle
            states:
              idle:
                transitions:
                  - on: season_change{from=autumn, to=winter} -> changed
              changed:
                goal: wander
        """,
    )

/** The calendar of the test, as the bridge of RealisticSeasons gives it. */
private class Calendar(
    var current: String?,
    var degrees: Double?,
) : SeasonProvider {
    override val id: NamespacedId = NamespacedId.of("test/seasons")

    override fun season(world: World): String? = current

    override fun temperature(
        world: World,
        location: Location,
    ): Double? = degrees
}

class SeasonTest {
    private var rig: BehaviorRig? = null

    private fun rig(
        species: String,
        calendar: () -> SeasonProvider?,
    ): BehaviorRig =
        BehaviorRig(
            mutableMapOf("species/horse.yml" to species),
            plugins = { it == "RealisticSeasons" },
            seasons = calendar,
        ).also {
            rig = it
            val report = it.load()
            assertTrue(!report.failed, report.diagnostics.toString())
        }

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    @Test
    @Tag("R-BRG-02")
    fun `the season and the temperature of the world are the values of the provider`() {
        val calendar = Calendar(Seasons.WINTER, -5.0)
        val rig = rig(WINTER) { calendar }
        val body = rig.spawn("horse")
        val brain = rig.behaviors.brain(body) ?: error("the animal has no behavior")

        rig.run(6)

        assertEquals(Seasons.WINTER, brain.value("season", emptyList()))
        assertEquals(-5.0, brain.value("temperature", emptyList()))
        assertEquals("activity/cold", rig.state(body))
    }

    @Test
    @Tag("R-BRG-02")
    fun `a season change sends the event with both seasons and the animal reacts`() {
        val calendar = Calendar(Seasons.AUTUMN, 8.0)
        val rig = rig(CHANGE) { calendar }
        val body = rig.spawn("horse")
        rig.run(6)
        assertEquals("activity/idle", rig.state(body))

        calendar.current = Seasons.WINTER
        rig.run(6)

        assertEquals("activity/changed", rig.state(body))
    }

    @Test
    @Tag("R-BRG-02")
    fun `without a provider there is no season and no change`() {
        val rig = rig(CHANGE) { null }
        val body = rig.spawn("horse")
        rig.run(6)

        assertEquals("activity/idle", rig.state(body))
    }
}
