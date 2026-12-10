package dev.roxandi.manimals.api.providers

import io.mockk.mockk
import org.bukkit.block.Block
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CropsTest {
    private val block = mockk<Block>()

    @Test
    fun `a crop is its planting, the reference of the planting and whether it is ripe`() {
        val crop = Crop(block, "customcrops:tomato", ripe = true)

        assertEquals(block, crop.block)
        assertEquals("customcrops:tomato", crop.id)
        assertTrue(crop.ripe)
        assertEquals(crop, crop.copy())
        assertEquals(crop.hashCode(), crop.copy().hashCode())
        assertEquals(crop, Crop(block, "customcrops:tomato", ripe = true))
        assertNotEquals(crop, Crop(block, "customcrops:tomato", ripe = false))
        assertTrue("customcrops:tomato" in crop.toString())
        assertFalse(crop.copy(ripe = false).ripe)
    }
}
