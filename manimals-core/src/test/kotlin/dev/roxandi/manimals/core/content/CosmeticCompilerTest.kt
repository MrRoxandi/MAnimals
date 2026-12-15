package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.Vec3
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.quill.core.MapNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-COS-01")
class CosmeticCompilerTest {
    private val diagnostics = mutableListOf<Diagnostic>()

    private fun compile(vararg files: Pair<String, String>) =
        compileCosmetics(
            files.associate { (id, text) -> "cosmetics/$id" to YamlLoader.load("$id.yml", text).root as MapNode },
            diagnostics,
        )

    @Test
    fun `the saddle of the examples has a render by template and species and a null default`() {
        val saddle =
            compile(
                "saddle" to
                    """
                    items: [minecraft:saddle, craftengine:stable:leather_saddle]
                    slot: saddle
                    render:
                      templates:
                        ungulate: { mode: part, part: saddle/leather }
                      species:
                        drake:
                          mode: attach
                          model: cosmetics/drake_saddle
                          bone: cos#saddle
                          fit: { offset: [0, 0.12, -0.3], rotation: [0, 0, 0], scale: 1.5 }
                      default: ~
                    variants:
                      color: { from: item_dye, tint: [strap, seat] }
                    hides: [mane_back]
                    enables: [riding]
                    conflicts: [armor]
                    requires: { stage: adult }
                    """.trimIndent(),
            ).getValue("saddle")
        assertEquals(mapOf("minecraft:saddle" to null, "craftengine:stable:leather_saddle" to null), saddle.items)
        assertEquals("saddle", saddle.slot)
        assertEquals(CosmeticRender.Part("saddle/leather"), saddle.templates["ungulate"])
        assertEquals(
            CosmeticRender.Attach(
                "cosmetics/drake_saddle",
                "cos#saddle",
                ModelTransform(Vec3(0.0, 0.12, -0.3), Vec3.ZERO, 1.5),
            ),
            saddle.species["drake"],
        )
        assertTrue(saddle.hasDefault)
        assertNull(saddle.default)
        assertEquals(mapOf("color" to listOf("strap", "seat")), saddle.tint)
        assertEquals(listOf("mane_back"), saddle.hides)
        assertEquals(listOf("riding"), saddle.enables)
        assertEquals(listOf("armor"), saddle.conflicts)
        assertEquals("adult", saddle.requiresStage)
        assertTrue(diagnostics.isEmpty())
    }

    @Test
    fun `items may map to variants and a composite holds its pieces`() {
        val result =
            compile(
                "bow" to
                    """
                    items:
                      craftengine:decor:bow_red: { variant: red }
                      craftengine:decor:bow_plain: {}
                    slot: bows
                    render:
                      default: { mode: attach, model: cosmetics/bow, size_from_bone: true }
                    """.trimIndent(),
                "harness" to
                    """
                    items: [craftengine:stable:cart_harness]
                    slot: harness
                    render:
                      templates:
                        ungulate:
                          mode: composite
                          pieces:
                            - { mode: part, part: harness/collar }
                            - { mode: attach, model: cosmetics/reins, bone: cos#head }
                            - { mode: nonsense }
                    """.trimIndent(),
            )
        assertEquals(
            mapOf("craftengine:decor:bow_red" to "red", "craftengine:decor:bow_plain" to null),
            result.getValue("bow").items,
        )
        assertEquals(
            CosmeticRender.Attach("cosmetics/bow", null, ModelTransform(), true),
            result.getValue("bow").default,
        )
        val pieces = (result.getValue("harness").templates["ungulate"] as CosmeticRender.Composite).pieces
        assertEquals(2, pieces.size)
    }

    @Test
    fun `a cosmetic with no render for any species is the error MA-COS-001`() {
        val result =
            compile(
                "nothing" to
                    """
                    items: [minecraft:stick]
                    slot: head
                    render:
                      default: ~
                    """.trimIndent(),
                "noslot" to
                    """
                    items: [minecraft:stick]
                    render:
                      default: { mode: part, part: a/b }
                    """.trimIndent(),
                "broken" to
                    """
                    items: 5
                    slot: head
                    render:
                      default: { mode: attach }
                      species: { horse: { mode: part } }
                    """.trimIndent(),
            )
        assertFalse(result.isNotEmpty())
        assertEquals(3, diagnostics.count { it.code == DiagnosticCode.NO_RENDER })
    }

    @Test
    fun `a bad fit and files of other kinds are read as far as they can be`() {
        val result =
            compile(
                "odd" to
                    """
                    items: [minecraft:stick]
                    slot: head
                    render:
                      default: { mode: attach, model: m, fit: { offset: [1, 2], scale: wide } }
                    """.trimIndent(),
            )
        assertEquals(ModelTransform(), (result.getValue("odd").default as CosmeticRender.Attach).fit)
        assertEquals(
            emptyMap<String, dev.roxandi.manimals.api.Cosmetic>(),
            compileCosmetics(mapOf("species/horse" to YamlLoader.load("h.yml", "a: 1").root as MapNode), diagnostics),
        )
    }
}
