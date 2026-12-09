@file:Suppress("MaxLineLength")

package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.core.behavior.ThreadsOfTest
import org.bukkit.Location
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock

private class FakeDisplay : TagDisplay {
    override var isValid = true
    var lines: List<String> = emptyList()
    var moved: Location? = null
    var removed = false

    override fun text(lines: List<String>) {
        this.lines = lines
    }

    override fun move(to: Location) {
        moved = to
    }

    override fun remove() {
        removed = true
        isValid = false
    }
}

class DebugTagsTest {
    private lateinit var server: ServerMock
    private lateinit var display: FakeDisplay
    private lateinit var tags: DebugTags
    private var lines: List<String>? = listOf("activity: idle")

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
        server.addSimpleWorld("world")
        display = FakeDisplay()
        tags = DebugTags(server, ThreadsOfTest(), { lines }) { display }
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun player() = server.addPlayer().also { it.teleport(Location(server.getWorld("world"), 0.0, 5.0, 0.0)) }

    @Test
    fun `a tag turns on and off`() {
        val body = player()
        assertTrue(tags.toggle(body))
        assertEquals(listOf("activity: idle"), display.lines)
        assertFalse(tags.toggle(body))
        assertTrue(display.removed)
    }

    @Test
    fun `a tag follows its animal and takes new text`() {
        val body = player()
        tags.toggle(body)
        lines = listOf("activity: walk")
        tags.tick()
        assertEquals(listOf("activity: walk"), display.lines)
        assertEquals(body.location.add(0.0, body.height + 0.5, 0.0).blockY, display.moved?.blockY)
    }

    @Test
    fun `a tag without lines or with a dead display is taken away`() {
        val body = player()
        tags.toggle(body)
        lines = null
        tags.tick()
        assertTrue(display.removed)

        display = FakeDisplay()
        tags.toggle(body)
        display.isValid = false
        tags.tick()
        assertTrue(display.removed)
    }

    @Test
    fun `stopping the plugin takes every tag away`() {
        val body = player()
        tags.toggle(body)
        tags.removeAll()
        assertTrue(display.removed)
        assertTrue(tags.toggle(body))
    }
}
