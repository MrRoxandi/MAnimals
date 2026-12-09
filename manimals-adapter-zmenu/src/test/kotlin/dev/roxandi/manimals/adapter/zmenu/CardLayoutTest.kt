package dev.roxandi.manimals.adapter.zmenu

import dev.roxandi.manimals.api.NamespacedId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CardLayoutTest {
    private val state =
        CardTab(
            id = NamespacedId.of("state"),
            slot = 10,
            permission = "manimals.card.state",
            lines = listOf("gui.card.need.hunger", "gui.card.weight"),
        )
    private val genes = CardTab(id = NamespacedId.of("genes"), slot = 11, permission = null, lines = emptyList())

    @Test
    fun `the card has one button per tab at its slot, in slot order`() {
        val yaml = cardYaml(listOf(genes, state)).lines()
        assertEquals("size: 27", yaml.first())
        assertEquals("name: \"%zmenu_manimals_title%\"", yaml[1])
        val slots = yaml.filter { it.trim().startsWith("slot:") }
        assertEquals(listOf("slot: 10", "slot: 11"), slots.map { it.trim() })
        assertTrue(yaml.contains("  tab0:"))
        assertTrue(yaml.contains("  tab1:"))
    }

    @Test
    fun `a tab with a permission is a view requirement of zMenu, a tab without one has none`() {
        val yaml = cardYaml(listOf(state, genes)).lines()
        assertEquals(1, yaml.count { it.trim() == "view-requirement:" })
        assertTrue(yaml.any { it.trim() == "permission: \"manimals.card.state\"" })
        assertFalse(yaml.any { it.trim() == "permission: \"null\"" })
    }

    @Test
    fun `every line of a tab is a placeholder and the button takes no item`() {
        val yaml = cardYaml(listOf(state)).lines()
        assertTrue(yaml.any { it.trim() == "name: \"%zmenu_manimals_0_title%\"" })
        assertEquals(
            listOf("        - \"%zmenu_manimals_0_0%\"", "        - \"%zmenu_manimals_0_1%\""),
            yaml.filter { it.trim().startsWith("- \"%zmenu_manimals_0_") },
        )
        assertEquals(1, yaml.count { it.trim() == "type: NONE" })
    }

    @Test
    fun `a card without tabs is still a valid inventory`() {
        val yaml = cardYaml(emptyList()).lines()
        assertEquals("items:", yaml.last())
    }
}

private fun String.lines(): List<String> = split('\n').dropLastWhile { it.isEmpty() }
