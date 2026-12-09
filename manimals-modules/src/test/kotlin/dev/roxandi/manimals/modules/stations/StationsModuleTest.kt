package dev.roxandi.manimals.modules.stations

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.StationUse
import dev.roxandi.manimals.modules.shared.FakeRegistries
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** R-STN-01: the module registers every built-in kind of station. */
@Tag("R-STN-01")
class StationsModuleTest {
    @Test
    fun `the module registers the seven station types with what an animal does at each`() {
        val registries = FakeRegistries()
        val module = StationsModule()

        module.onLoad(registries)

        val registered = registries.stations.all().associate { it.id.path to it.use }
        assertEquals(StationsModule.TYPES, registered)
        assertEquals(StationUse.FEED, registered["feed"])
        assertEquals(StationUse.DRINK, registered["water"])
        assertEquals(StationUse.HOME, registered["stall"])
        assertEquals(NamespacedId.of("nest"), registries.stations.get(NamespacedId.of("nest"))?.id)
    }
}
