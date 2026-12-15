package dev.roxandi.manimals.modules.cosmetics.domain

import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticReasons
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.engine.model.BoneSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val SPECIES = CosmeticRender.Part("saddle/species")
private val TEMPLATE = CosmeticRender.Part("saddle/template")
private val FAR = CosmeticRender.Part("saddle/far")
private val DEFAULT = CosmeticRender.Part("saddle/default")
private val SKIN = CosmeticRender.Part("saddle/skin")

private fun cosmetic(
    species: Map<String, CosmeticRender?> = emptyMap(),
    templates: Map<String, CosmeticRender?> = emptyMap(),
    hasDefault: Boolean = false,
    default: CosmeticRender? = null,
) = Cosmetic("saddle", mapOf("minecraft:saddle" to null), "saddle", species, templates, hasDefault, default)

class CosmeticRulesTest {
    @Test
    @Tag("R-COS-04")
    fun `the render is the first level that names the species`() {
        val all =
            cosmetic(
                species = mapOf("horse" to SPECIES),
                templates = mapOf("near" to TEMPLATE, "far" to FAR),
                hasDefault = true,
                default = DEFAULT,
            )
        assertEquals(Lookup.Found(SKIN), lookup(all, "horse", listOf("near", "far"), mapOf("saddle" to SKIN)))
        assertEquals(Lookup.Found(SPECIES), lookup(all, "horse", listOf("near", "far")))
        assertEquals(Lookup.Found(TEMPLATE), lookup(all, "mule", listOf("near", "far")))
        assertEquals(Lookup.Found(FAR), lookup(all, "mule", listOf("other", "far")))
        assertEquals(Lookup.Found(DEFAULT), lookup(all, "cow", listOf("other")))
    }

    @Test
    @Tag("R-COS-04")
    fun `a null render stops the search and no level at all is missing`() {
        val hidden = cosmetic(species = mapOf("horse" to null), hasDefault = true, default = DEFAULT)
        assertEquals(Lookup.Forbidden, lookup(hidden, "horse", emptyList()))
        assertEquals(Lookup.Found(DEFAULT), lookup(hidden, "cow", emptyList()))
        assertEquals(Lookup.Forbidden, lookup(cosmetic(hasDefault = true), "cow", emptyList()))
        assertEquals(Lookup.Missing, lookup(cosmetic(), "cow", emptyList()))
        assertEquals(Lookup.Forbidden, lookup(hidden, "horse", emptyList(), mapOf("saddle" to null)))
        assertEquals(
            Lookup.Found(SPECIES),
            lookup(
                cosmetic(species = mapOf("horse" to SPECIES)),
                "horse",
                emptyList(),
                mapOf("other" to SKIN),
            ),
        )
    }

    @Test
    fun `the bones a render needs and the ones the model lacks`() {
        val attach = CosmeticRender.Attach("cosmetics/bow", "cos#head")
        val free = CosmeticRender.Attach("cosmetics/bow", null)
        val both = CosmeticRender.Composite(listOf(CosmeticRender.Part("harness/collar"), attach, free))
        assertEquals(listOf("part#harness/collar", "cos#head"), bonesOf(both))
        assertTrue(hasBone("cos#head", listOf("cos#head@large")))
        assertTrue(hasBone("cos#head@small", listOf("cos#head@large")))
        assertFalse(hasBone("cos#tail", listOf("cos#head@large", "part#saddle/leather")))
        assertFalse(lacksBone(both, listOf("part#harness/collar", "cos#head@small")))
        assertTrue(lacksBone(both, listOf("cos#head")))
        assertFalse(lacksBone(free, emptyList()))
    }

    @Test
    fun `separate models are counted`() {
        val attach = CosmeticRender.Attach("m", "cos#a")
        assertEquals(0, attaches(CosmeticRender.Part("a/b")))
        assertEquals(1, attaches(attach))
        assertEquals(2, attaches(CosmeticRender.Composite(listOf(attach, attach, CosmeticRender.Part("a/b")))))
    }

    @Test
    @Tag("R-COS-06")
    fun `the size comes from the bone and falls back to a smaller one, then a larger one`() {
        assertEquals(BoneSize.LARGE, sizeOf("cos#head@large"))
        assertNull(sizeOf("cos#head"))
        assertNull(sizeOf("plain"))
        val all = setOf(BoneSize.SMALL, BoneSize.MEDIUM, BoneSize.LARGE)
        assertEquals(BoneSize.MEDIUM, pickSize(BoneSize.MEDIUM, all))
        assertEquals(BoneSize.SMALL, pickSize(BoneSize.MEDIUM, setOf(BoneSize.SMALL, BoneSize.LARGE)))
        assertEquals(BoneSize.MEDIUM, pickSize(BoneSize.LARGE, setOf(BoneSize.SMALL, BoneSize.MEDIUM)))
        assertEquals(BoneSize.LARGE, pickSize(BoneSize.SMALL, setOf(BoneSize.LARGE)))
        assertNull(pickSize(BoneSize.SMALL, emptySet()))
    }

    private val ok =
        Fitting(Lookup.Found(SPECIES), false, "adult", null, true, 1, 0, false, 0, 0, null)

    @Test
    @Tag("R-COS-05")
    fun `every reason to refuse is checked in turn`() {
        assertNull(refusal(ok))
        assertEquals(CosmeticReasons.NO_RENDER, refusal(ok.copy(lookup = Lookup.Missing)))
        assertEquals(CosmeticReasons.NO_RENDER, refusal(ok.copy(lookup = Lookup.Forbidden)))
        assertEquals(CosmeticReasons.NO_BONE, refusal(ok.copy(lacksBone = true)))
        assertEquals(CosmeticReasons.STAGE, refusal(ok.copy(requiresStage = "adult", stage = "baby")))
        assertNull(refusal(ok.copy(requiresStage = "adult")))
        assertEquals(CosmeticReasons.NO_SLOT, refusal(ok.copy(slotKnown = false)))
        assertEquals(CosmeticReasons.CONFLICT, refusal(ok.copy(conflicts = true)))
        assertEquals(CosmeticReasons.SLOT_FULL, refusal(ok.copy(occupied = 1)))
        assertEquals(CosmeticReasons.TOO_MANY, refusal(ok.copy(maxAttached = 2, attached = 2, adds = 1)))
        assertNull(refusal(ok.copy(maxAttached = 3, attached = 2, adds = 1)))
        assertEquals(CosmeticReasons.NO_RENDER, refusal(ok.copy(lookup = Lookup.Missing, lacksBone = true)))
    }
}
