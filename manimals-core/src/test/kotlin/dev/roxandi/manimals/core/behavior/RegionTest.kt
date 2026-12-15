package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.api.providers.ProtectionProvider
import org.bukkit.Location
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

// R-BRG-04: the words `region()` and `region_flag()` of the bridge of WorldGuard.
private val REGIONS =
    horse(
        """
        regions:
          activity:
            initial: idle
            states:
              idle:
                transitions:
                  - when: region(farm) & !region_flag(ride) -> guarded
              guarded:
                goal: wander
        """,
    )

private class Regions(
    val regions: Set<String>,
    val denied: Set<String>,
) : ProtectionProvider {
    override val id: NamespacedId = NamespacedId.of("test/regions")

    override fun allowed(
        flag: String,
        location: Location,
        player: Player?,
    ): Boolean = flag !in denied

    override fun regions(location: Location): Set<String> = regions
}

class RegionTest {
    private var rig: BehaviorRig? = null

    private fun rig(guard: () -> ProtectionProvider?): BehaviorRig =
        BehaviorRig(
            mutableMapOf("species/horse.yml" to REGIONS),
            plugins = { it == "WorldGuard" },
            protection = guard,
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
    @Tag("R-BRG-04")
    fun `the animal sees the region it stands in and the flags it is denied`() {
        val guard = Regions(setOf("farm"), setOf(ProtectionFlags.RIDE))
        val rig = rig { guard }
        val body = rig.spawn("horse")
        val brain = rig.behaviors.brain(body) ?: error("the animal has no behavior")
        rig.run(6)

        assertEquals(true, brain.value("region", listOf("farm")))
        assertEquals(false, brain.value("region", listOf("town")))
        assertEquals(false, brain.value("region_flag", listOf("ride")))
        assertEquals(false, brain.value("region_flag", listOf("manimals-ride")))
        assertEquals(true, brain.value("region_flag", listOf("fly")))
        assertEquals("activity/guarded", rig.state(body))
    }

    @Test
    @Tag("R-BRG-04")
    fun `without a provider no region is there and every flag allows`() {
        val rig = rig { null }
        val body = rig.spawn("horse")
        val brain = rig.behaviors.brain(body) ?: error("the animal has no behavior")
        rig.run(6)

        assertEquals(false, brain.value("region", listOf("farm")))
        assertEquals(true, brain.value("region_flag", listOf("ride")))
        assertEquals("activity/idle", rig.state(body))
    }
}
