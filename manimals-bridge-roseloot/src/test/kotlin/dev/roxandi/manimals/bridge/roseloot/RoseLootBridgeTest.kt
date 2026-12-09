package dev.roxandi.manimals.bridge.roseloot

import dev.rosewood.roseloot.api.RoseLootAPI
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.DeathCauses
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.LootContext
import dev.roxandi.manimals.testkit.FakeRegistries
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class RoseLootBridgeTest {
    private val context =
        LootContext(
            animal = mockk<Animal>(),
            species = mockk<CompiledSpecies>(),
            breed = "arab",
            weight = 0.8,
            cause = DeathCauses.PLAYER,
            killer = null,
            entity = mockk<Entity>(),
            location = mockk<Location>(),
            quality = 4,
        )

    @Test
    fun `the module registers its provider under the word of the content`() {
        val registries = FakeRegistries()
        RoseLootBridge().onLoad(registries)

        val provider = registries.lootProviders.all().single()
        assertEquals("roseloot", provider.namespace)
        assertEquals(NamespacedId.of("roseloot"), provider.id)
    }

    @Test
    @Tag("R-BRG-06")
    fun `the table and the context of the animal reach RoseLoot`() {
        val glue = mockk<RoseLootGlue>()
        every { glue.drop("chicken", context) } returns true

        assertTrue(RoseLootProvider(glue).drop("chicken", context))
        verify(exactly = 1) { glue.drop("chicken", context) }
    }

    @Test
    @Tag("R-BRG-06")
    fun `a table RoseLoot does not know leaves the own drops of the species`() {
        val glue = mockk<RoseLootGlue>()
        every { glue.drop("nothing", context) } returns false

        assertFalse(RoseLootProvider(glue).drop("nothing", context))
    }

    @Test
    @Tag("R-BRG-06")
    fun `a missing table of the plugin is not dropped`() {
        val api = mockk<RoseLootAPI>()
        mockkStatic(RoseLootAPI::class)
        try {
            every { RoseLootAPI.getInstance() } returns api
            every { api.getLootTable("nothing") } returns null

            assertFalse(BukkitRoseLootGlue.drop("nothing", context))
        } finally {
            unmockkStatic(RoseLootAPI::class)
        }
    }
}
