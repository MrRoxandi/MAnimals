package dev.roxandi.manimals.engine.feeding

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val TAGS =
    mapOf(
        "grain" to setOf("minecraft:wheat", "minecraft:hay_block"),
        "seeds" to setOf("minecraft:wheat_seeds"),
        "herbivore" to setOf("minecraft:wheat", "minecraft:hay_block", "minecraft:wheat_seeds"),
    )

class FoodTest {
    @Test
    @Tag("R-PRD-01")
    fun `an item belongs to the diet when any ration contains it`() {
        assertTrue(Ration.matches(listOf("seeds"), TAGS, "minecraft:wheat_seeds"))
        assertTrue(Ration.matches(listOf("grain", "seeds"), TAGS, "minecraft:wheat"))
        assertFalse(Ration.matches(listOf("grain"), TAGS, "minecraft:beef"))
    }

    @Test
    @Tag("R-PRD-01")
    fun `a diet of nothing eats nothing and an unknown ration is empty`() {
        assertFalse(Ration.matches(emptyList(), TAGS, "minecraft:wheat"))
        assertFalse(Ration.matches(listOf("meat"), TAGS, "minecraft:wheat"))
        // A `#` prefix is tolerated: the list is a set of ration names.
        assertTrue(Ration.matches(listOf("#grain"), TAGS, "minecraft:wheat"))
    }

    @Test
    @Tag("R-PRD-02")
    fun `the favourite food is an item or a ration`() {
        assertTrue(Ration.favorite("minecraft:wheat", TAGS, "minecraft:wheat"))
        assertTrue(Ration.favorite("grain", TAGS, "minecraft:hay_block"))
        assertTrue(Ration.favorite("wheat", TAGS, "minecraft:wheat"))
        assertFalse(Ration.favorite("minecraft:wheat", TAGS, "minecraft:beef"))
        assertFalse(Ration.favorite("meat", TAGS, "minecraft:wheat"))
        assertFalse(Ration.favorite(null, TAGS, "minecraft:wheat"))
    }

    @Test
    @Tag("R-PRD-02")
    fun `quality three is normal and one and five scale it`() {
        assertEquals(1.0, FoodQuality.multiplier(3))
        assertEquals(1.0 / 3.0, FoodQuality.multiplier(1), 1e-12)
        assertEquals(5.0 / 3.0, FoodQuality.multiplier(5), 1e-12)
        assertEquals(20.0, FoodQuality.satiety(3, 20.0))
        assertEquals(20.0 / 3.0, FoodQuality.satiety(1, 20.0), 1e-12)
        assertEquals(0.02, FoodQuality.weight(3, 0.02))
        assertEquals(0.1 / 3.0, FoodQuality.weight(5, 0.02), 1e-12)
    }

    @Test
    @Tag("R-PRD-02")
    fun `a quality outside one to five is kept inside`() {
        assertEquals(FoodQuality.multiplier(FoodQuality.MIN), FoodQuality.multiplier(0))
        assertEquals(FoodQuality.multiplier(FoodQuality.MAX), FoodQuality.multiplier(9))
    }
}
