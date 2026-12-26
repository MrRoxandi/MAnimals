package dev.roxandi.manimals.bridge.worldguard

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.providers.ProtectionFlags
import dev.roxandi.manimals.testkit.FakeRegistries
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class WorldGuardBridgeTest {
    private val place = mockk<Location>()
    private val player = mockk<Player>()

    @Test
    @Tag("R-BRG-04")
    fun `the module gives WorldGuard its flags and registers its provider`() {
        val glue = mockk<WorldGuardGlue>(relaxed = true)
        val registries = FakeRegistries()
        WorldGuardBridge { glue }.onLoad(registries)

        verify(exactly = 1) { glue.registerFlags(ProtectionFlags.ALL) }
        assertEquals(
            listOf(
                "manimals-ride",
                "manimals-fly",
                "manimals-breed",
                "manimals-wild-spawn",
                "manimals-damage",
                "manimals-theft",
                "manimals-pet-enter",
                "manimals-recall",
            ),
            ProtectionFlags.ALL,
        )
        assertEquals(
            NamespacedId.of("worldguard"),
            registries.protectionProviders
                .all()
                .single()
                .id,
        )
    }

    @Test
    @Tag("R-BRG-04")
    fun `each flag is asked of WorldGuard with the place and the player`() {
        val glue = mockk<WorldGuardGlue>()
        ProtectionFlags.ALL.forEach { every { glue.allowed(it, place, player) } returns (it != ProtectionFlags.RIDE) }
        val provider = WorldGuardProvider(glue)

        assertFalse(provider.allowed(ProtectionFlags.RIDE, place, player))
        listOf(ProtectionFlags.FLY, ProtectionFlags.BREED, ProtectionFlags.WILD_SPAWN, ProtectionFlags.DAMAGE)
            .forEach { assertTrue(provider.allowed(it, place, player), it) }
    }

    @Test
    @Tag("R-BRG-04")
    fun `a flag that is not ours and a place without a player are allowed or passed on`() {
        val glue = mockk<WorldGuardGlue>()
        every { glue.allowed(ProtectionFlags.BREED, place, null) } returns false
        val provider = WorldGuardProvider(glue)

        assertTrue(provider.allowed("pvp", place, player))
        assertFalse(provider.allowed(ProtectionFlags.BREED, place))
    }

    @Test
    @Tag("R-BRG-04")
    fun `the regions of a place come from WorldGuard`() {
        val glue = mockk<WorldGuardGlue>()
        every { glue.regions(place) } returns setOf("farm", "spawn")

        assertEquals(setOf("farm", "spawn"), WorldGuardProvider(glue).regions(place))
    }
}
