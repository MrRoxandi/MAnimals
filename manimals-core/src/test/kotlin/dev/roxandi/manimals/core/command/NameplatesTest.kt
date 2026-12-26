package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.behavior.ThreadsOfTest
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.PlayerMock

/** One plate of a test. */
private class FakePlate : TagDisplay {
    override var isValid = true
    var lines: List<String> = emptyList()
    var removed = false

    override fun text(lines: List<String>) {
        this.lines = lines
    }

    override fun move(to: Location) = Unit

    override fun remove() {
        removed = true
        isValid = false
    }

    val shown: Boolean get() = lines.isNotEmpty() && !removed
}

private class Observer(
    server: ServerMock,
    name: String,
) : PlayerMock(server, name) {
    var clear = true

    override fun hasLineOfSight(other: Entity): Boolean = clear
}

class NameplatesTest {
    private lateinit var server: ServerMock
    private lateinit var player: Observer
    private lateinit var plate: FakePlate
    private lateinit var plates: Nameplates
    private var rows: List<String>? = listOf("Cow", "* ########")
    private var debug = false

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
        val world = server.addSimpleWorld("world")
        player = Observer(server, "Alice").also(server::addPlayer)
        player.teleport(Location(world, 0.0, 5.0, 0.0))
        world.spawnEntity(Location(world, 1.0, 5.0, 0.0), EntityType.COW)
        plate = FakePlate()
        plates = Nameplates(server, ThreadsOfTest(), radius = { 5.0 }, rows = { rows }, isDebug = { debug }) { plate }
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun cow(): Entity = checkNotNull(server.getWorld("world")).getEntities().first { it.type == EntityType.COW }

    @Test
    fun `multiple observers share a plate and a dead display is replaced`() {
        val other = Observer(server, "Bob").also(server::addPlayer)
        other.teleport(player.location)
        player.isSneaking = true
        other.isSneaking = true
        val displays = mutableListOf<FakePlate>()
        val shared =
            Nameplates(server, ThreadsOfTest(), { 5.0 }, { if (it == cow()) rows else null }, { false }) {
                FakePlate().also(displays::add)
            }
        shared.tick()
        rows = listOf("Hungry")
        shared.tick()
        val original = displays.single()
        assertTrue("Hungry" in original.lines)
        original.isValid = false
        shared.tick()
        assertTrue(original.removed)
        assertTrue(displays.size == 2 && displays.last().shown)

        player.clear = false
        shared.tick()
        assertTrue(displays.size == 2 && displays.last().shown)
        other.clear = false
        shared.tick()
        assertTrue(displays.all { it.removed })
    }

    @Test
    fun `a sneaking player near an animal sees its nameplate`() {
        player.isSneaking = true
        plates.tick()

        assertTrue(plate.shown)
        assertTrue(plate.lines.contains("Cow"))
    }

    @Test
    fun `a player who does not sneak sees nothing`() {
        plates.tick()

        assertFalse(plate.shown)
    }

    @Test
    fun `the plate goes away when the player stands up`() {
        player.isSneaking = true
        plates.tick()
        assertTrue(plate.shown)

        player.isSneaking = false
        plates.tick()

        assertTrue(plate.removed)
    }

    @Test
    fun `the plate gives way to the debug tag`() {
        debug = true
        player.isSneaking = true
        plates.tick()

        assertFalse(plate.shown)
    }

    @Test
    fun `the plate goes away when the card is turned off`() {
        player.isSneaking = true
        rows = null
        plates.tick()

        assertFalse(plate.shown)
    }

    @Test
    fun `stopping the plugin takes the plate away`() {
        player.isSneaking = true
        plates.tick()
        plates.removeAll()

        assertTrue(plate.removed)
        assertTrue(cow().isValid)
    }
}
