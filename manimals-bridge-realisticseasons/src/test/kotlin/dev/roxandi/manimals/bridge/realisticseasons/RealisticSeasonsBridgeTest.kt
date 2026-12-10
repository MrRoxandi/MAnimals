package dev.roxandi.manimals.bridge.realisticseasons

import dev.roxandi.manimals.api.providers.SeasonProvider
import dev.roxandi.manimals.api.providers.Seasons
import dev.roxandi.manimals.testkit.FakeRegistries
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.World
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class RealisticSeasonsBridgeTest {
    private val world: World = mockk()

    @Test
    @Tag("R-BRG-01")
    fun `the module registers its provider under its namespace`() {
        val registries = FakeRegistries()
        RealisticSeasonsBridge { RealisticSeasonsProvider(mockk(relaxed = true)) }.onLoad(registries)

        assertEquals(listOf(RealisticSeasonsProvider.ID), registries.seasonProviders.all().map { it.id })
    }

    @Test
    @Tag("R-BRG-02")
    fun `the season of the plugin becomes the word of the content`() {
        val glue = mockk<RealisticSeasonsGlue>()
        every { glue.season(world) } returns "Winter"

        assertEquals(Seasons.WINTER, RealisticSeasonsProvider(glue).season(world))
    }

    @Test
    @Tag("R-BRG-02")
    fun `the FALL of the plugin is autumn and its DISABLED is no season`() {
        val glue = mockk<RealisticSeasonsGlue>()
        val off = mockk<World>()
        every { glue.season(world) } returns "FALL"
        every { glue.season(off) } returns "DISABLED"

        assertEquals(Seasons.AUTUMN, RealisticSeasonsProvider(glue).season(world))
        assertNull(RealisticSeasonsProvider(glue).season(off))
    }

    @Test
    @Tag("R-BRG-02")
    fun `a world the plugin has no calendar for has no season`() {
        val glue = mockk<RealisticSeasonsGlue>()
        every { glue.season(world) } returns null
        every { glue.season(any()) } returns "Monsoon"

        assertNull(RealisticSeasonsProvider(glue).season(world))
        assertNull(RealisticSeasonsProvider(glue).season(mockk()))
    }

    @Test
    @Tag("R-BRG-02")
    fun `the temperature of a place is the value of the plugin`() {
        val glue = mockk<RealisticSeasonsGlue>()
        val at = mockk<Location>()
        every { glue.temperature(world, at) } returns -7.5

        assertEquals(-7.5, RealisticSeasonsProvider(glue).temperature(world, at))
        verify { glue.temperature(world, at) }
    }

    @Test
    @Tag("R-BRG-02")
    fun `a place without a temperature has none instead of a broken condition`() {
        val glue = mockk<RealisticSeasonsGlue>()
        val at = mockk<Location>()
        every { glue.temperature(world, at) } returns null
        every { glue.temperature(world, any()) } returns Double.NaN

        assertNull(RealisticSeasonsProvider(glue).temperature(world, at))
        assertNull(RealisticSeasonsProvider(glue).temperature(world, mockk()))
    }
}
