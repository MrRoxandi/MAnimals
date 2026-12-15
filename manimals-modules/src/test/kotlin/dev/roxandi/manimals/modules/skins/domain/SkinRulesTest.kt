package dev.roxandi.manimals.modules.skins.domain

import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.SkinReasons
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class SkinRulesTest {
    @Test
    @Tag("R-SKIN-03")
    fun `a skin lacking a tag bone of the base model is told by name, a size suffix does not matter`() {
        val base = setOf("part#saddle", "cos#head@large", "seat#rider", "body", "tail")
        assertEquals(setOf("seat#rider"), missingTags(base, setOf("part#saddle", "cos#head", "body")))
        assertEquals(emptySet<String>(), missingTags(base, base + "extra"))
        assertEquals(emptySet<String>(), missingTags(setOf("body"), emptySet()))
    }

    @Test
    @Tag("R-SKIN-02")
    fun `only the skins of the species that someone owns can be put on`() {
        val known = setOf("black", "pinto", "ghost")
        assertEquals(setOf("black", "ghost"), usable(known, setOf("black", "other"), emptySet(), setOf("ghost")))
        assertEquals(emptySet<String>(), usable(known))
    }

    @Test
    @Tag("R-SKIN-01")
    fun `a skin is refused for the first reason that holds, the plain look never`() {
        val known = setOf("black", "pinto")
        assertNull(refusal(null, known, emptySet(), true))
        assertEquals(SkinReasons.UNKNOWN, refusal("red", known, known, false))
        assertEquals(SkinReasons.NOT_OWNED, refusal("pinto", known, setOf("black"), false))
        assertEquals(SkinReasons.TAGS, refusal("black", known, known, true))
        assertNull(refusal("black", known, known, false))
    }

    @Test
    @Tag("R-SKIN-01")
    fun `the rare colour takes its share of the line in the order of the ids`() {
        val chances = mapOf("pinto" to 0.2, "black" to 0.1, "none" to 0.0)
        assertEquals("black", rolled(chances, 0.05))
        assertEquals("pinto", rolled(chances, 0.1))
        assertEquals("pinto", rolled(chances, 0.29))
        assertNull(rolled(chances, 0.31))
        assertNull(rolled(emptyMap(), 0.0))
    }

    @Test
    @Tag("R-SKIN-01")
    fun `a rare skin of a gene needs the alleles in either order`() {
        val genes = mapOf("color" to Gene.Alleles("c", "C"), "size" to Gene.Number(1.0))
        assertTrue(geneMatches("color=cC", genes))
        assertTrue(geneMatches("color=Cc", genes))
        assertFalse(geneMatches("color=cc", genes))
        assertFalse(geneMatches("size=1", genes))
        assertFalse(geneMatches("coat=cc", genes))
        assertFalse(geneMatches("color", genes))
    }

    @Test
    @Tag("R-SKIN-01")
    fun `only the rare skins a newborn qualifies for have a chance`() {
        val skins =
            listOf(
                CompiledSkin("cremello", rarity = 1.0, gene = "color=cc"),
                CompiledSkin("albino", rarity = 0.1),
                CompiledSkin("plain"),
                CompiledSkin("golden", rarity = 0.5, gene = "color=gg"),
            ).associateBy { it.id }
        assertEquals(
            mapOf("cremello" to 1.0, "albino" to 0.1),
            chances(skins, mapOf("color" to Gene.Alleles("c", "c"))),
        )
        assertEquals(mapOf("albino" to 0.1), chances(skins, emptyMap()))
    }
}
