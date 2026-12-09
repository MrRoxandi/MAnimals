package dev.roxandi.manimals.core.stations

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** R-STN-01…03: the `stations` section of `config.yml`. */
class StationSettingsTest {
    private fun read(config: String?): Pair<StationSettings, List<Diagnostic>> {
        val diagnostics = mutableListOf<Diagnostic>()
        val root = config?.let { YamlLoader.load("config.yml", it).root as? MapNode }
        return stationSettings(root, diagnostics) to diagnostics
    }

    @Test
    @Tag("R-STN-01")
    fun `without the section a barrel feeds, a cauldron waters and the search is sixteen blocks`() {
        val (settings, diagnostics) = read(null)

        assertEquals(StationSettings(), settings)
        assertEquals(16.0, settings.searchRadius)
        assertEquals("feed", settings.blocks["minecraft:barrel"])
        assertEquals("water", settings.blocks["minecraft:water_cauldron"])
        assertEquals(3, settings.waterQuality)
        assertEquals(0.25, settings.dirtPerAnimalHour)
        assertEquals(emptyList<Any>(), diagnostics)
    }

    @Test
    @Tag("R-STN-01")
    fun `the section sets the radius, the blocks, the water and the tools`() {
        val (settings, diagnostics) =
            read(
                """
                stations:
                  search_radius: 32
                  blocks: { barrel: feed, minecraft:cauldron: water, hay_block: stall }
                  water_quality: 5
                  dirt_per_animal_hour: 0.5
                  cleaning_items: [minecraft:brush]
                """,
            )

        assertEquals(32.0, settings.searchRadius)
        assertEquals(
            mapOf(
                "minecraft:barrel" to "feed",
                "minecraft:cauldron" to "water",
                "minecraft:hay_block" to "stall",
            ),
            settings.blocks,
        )
        assertEquals(5, settings.waterQuality)
        assertEquals(0.5, settings.dirtPerAnimalHour)
        assertEquals(listOf("minecraft:brush"), settings.cleaningItems)
        assertEquals(emptyList<Any>(), diagnostics)
    }

    @Test
    @Tag("R-STN-01")
    fun `a wrong value keeps the default and is reported`() {
        val (settings, diagnostics) =
            read(
                """
                stations:
                  search_radius: far
                  water_quality: 9
                  dirt_per_animal_hour: -1
                  cleaning_items: shovel
                """,
            )

        assertEquals(StationSettings(), settings)
        assertEquals(4, diagnostics.size)
        assertTrue(diagnostics.all { it.message.startsWith("stations.") }, diagnostics.toString())
    }
}
