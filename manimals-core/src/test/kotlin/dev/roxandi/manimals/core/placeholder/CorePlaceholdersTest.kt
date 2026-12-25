package dev.roxandi.manimals.core.placeholder

import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.animal.Individual
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.util.Vector
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.HorseMock
import java.util.UUID

class CorePlaceholdersTest {
    private lateinit var server: ServerMock

    private val animal =
        Individual(
            id = UUID.randomUUID(),
            species = NamespacedId.of("horse"),
            breed = null,
            seed = 1,
            genes = mapOf("speed" to Gene.Number(0.3)),
        )

    private val placeholders =
        CorePlaceholders({ 5 }, { entity -> (entity as? HorseMock)?.let { animal } }, { "fear" }) { null }

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    @Test
    @Tag("R-BRG-07")
    fun `count is the number of loaded animals and an unknown key has no value`() {
        assertEquals("5", placeholders.value("count", null))
        assertNull(placeholders.value("nope", null))
        assertEquals("manimals:core", placeholders.id.toString())
    }

    @Test
    @Tag("R-BRG-07")
    fun `the mount values are there only while the player rides an animal`() {
        val player: Player = server.addPlayer()
        // Not riding anything: the bridges show an empty tag.
        assertNull(placeholders.value("mount_mood", player))
        assertNull(placeholders.value("mount_speed", player))

        val world = server.addSimpleWorld("world")
        val horse = world.spawn(Location(world, 0.0, 5.0, 0.0), HorseMock::class.java)
        horse.velocity = Vector(0.3, 0.0, 0.4)
        val riding = CorePlaceholders({ 5 }, { animal }, { "fear" }, stamina = { 0.5 }) { horse }

        assertEquals("fear", riding.value("mount_mood", player))
        // 0.5 blocks a tick is 10 blocks a second.
        assertEquals("10.0", riding.value("mount_speed", player))
        assertEquals("50", riding.value("mount_stamina", player))
        val unmanaged = CorePlaceholders({ 5 }, { null }, { "fear" }, stamina = { 1.0 }) { horse }
        assertNull(unmanaged.value("mount_speed", player))
        assertNull(unmanaged.value("mount_stamina", player))
        val disabled = CorePlaceholders({ 5 }, { animal }, { "fear" }) { horse }
        assertNull(disabled.value("mount_stamina", player))
    }

    @Test
    fun `the core leaves the placeholders of other plugins alone`() {
        assertEquals("%player_name%", UnknownPlaceholders.replace("%player_name%", null))
    }
}
