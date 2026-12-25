package dev.roxandi.manimals.core.content

import dev.roxandi.manimals.api.CompiledBreed
import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.CosmeticRender
import dev.roxandi.manimals.api.CosmeticSlotSpec
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.StageAppearance
import dev.roxandi.manimals.api.StageSpec
import dev.roxandi.manimals.api.providers.ModelBackend
import dev.roxandi.manimals.api.providers.ModelTransform
import dev.roxandi.manimals.api.providers.Vec3
import dev.roxandi.manimals.core.command.sampleSpecies
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.manimals.testkit.FakeModelBackend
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

    @Test
    @Tag("R-SKIN-03")
    fun `validate rejects skin missing a seat even without a cosmetic catalog`() {
        val skin = CompiledSkin("ghost", stages = mapOf("adult" to StageAppearance("ghost")))
        val horse =
            sampleSpecies().copy(
                stages = listOf(StageSpec("adult", "horse", null, 1.0, null, true)),
                skins = mapOf("ghost" to skin),
            )
        val backend =
            object : ModelBackend by FakeModelBackend() {
                override fun listBones(model: NamespacedId) =
                    when (model.path) {
                        "horse" -> setOf("seat#rider")
                        "ghost" -> setOf("body")
                        else -> emptySet()
                    }
            }
        cosmeticMatrix(listOf(horse), emptyList(), backend, diagnostics)
        assertEquals(DiagnosticCode.SKIN_BONES, diagnostics.single().code)
        assertEquals("ERROR", diagnostics.single().severity.name)
        diagnostics.clear()
        val common = skin.copy(stages = mapOf("*" to StageAppearance("ghost"), "adult" to StageAppearance(scale = 1.1)))
        cosmeticMatrix(listOf(horse.copy(skins = mapOf("ghost" to common))), emptyList(), backend, diagnostics)
        assertEquals(DiagnosticCode.SKIN_BONES, diagnostics.single().code)
        diagnostics.clear()
        val pony = CompiledBreed("pony", null, emptyMap(), mapOf("adult" to StageAppearance("ghost")))
        val restricted =
            horse.copy(
                breeds = mapOf("pony" to pony),
                skins = mapOf("ghost" to skin.copy(breeds = setOf("pony"))),
            )
        cosmeticMatrix(listOf(restricted), emptyList(), backend, diagnostics)
        assertTrue(diagnostics.isEmpty(), diagnostics.toString())
        diagnostics.clear()
        val paint = skin.copy(stages = mapOf("adult" to StageAppearance(textures = "paint")))
        val painted = horse.copy(skins = mapOf("ghost" to paint))
        cosmeticMatrix(listOf(painted), emptyList(), backend, diagnostics)
        assertEquals(DiagnosticCode.SKIN_BONES, diagnostics.single().code)
    }

    @Test
    @Tag("R-COS-05")
    fun `matrix distinguishes missing bones from disabled renders and unknown models`() {
        val horse =
            sampleSpecies().copy(
                stages = listOf(StageSpec("adult", "stable/horse", null, 1.0, null, true)),
                templates = listOf("herd"),
                cosmeticSlots = mapOf("head" to CosmeticSlotSpec(1, listOf("cos#head"), 1)),
            )
        val backend =
            object : ModelBackend by FakeModelBackend() {
                override fun listBones(model: NamespacedId) = setOf("cos#head@large", "part#hat/blue@large", "part#bad")
            }
        val catalog =
            compile(
                "hat" to "slot: head\nrender: {templates: {herd: {mode: part, part: hat/blue}}}",
                "bow" to "slot: head\nrender: {default: {mode: attach, model: bow, bone: 'cos#head'}}",
                "bad" to "slot: head\nrender: {default: {mode: part, part: missing}}",
                "off" to "slot: head\nrender: {species: {horse: ~}, default: {mode: part, part: hat}}",
            ).values

        fun run(models: ModelBackend?) = cosmeticMatrix(listOf(horse), catalog, models, diagnostics).map { it.last() }
        assertEquals(listOf('?', '?', '?', '-'), run(null))
        assertTrue(diagnostics.isEmpty(), diagnostics.toString())
        assertEquals(listOf('+', '+', '!', '-'), run(backend))
        assertEquals(listOf(DiagnosticCode.INVALID_BONE, DiagnosticCode.MISSING_BONE), diagnostics.map { it.code })
    }

    @Test
    @Tag("R-COS-01")
    fun `all documented cosmetic files compile together`() {
        val files =
            java.io
                .File("../docs/examples/cosmetics")
                .listFiles()!!
                .filter { it.extension == "yml" }
        val catalog = compile(*files.map { it.nameWithoutExtension to it.readText() }.toTypedArray())
        assertTrue(diagnostics.isEmpty(), diagnostics.toString())
        assertEquals(files.size, catalog.size)
        assertTrue(catalog.values.any { it.effects.animations["run"] == "bow_flutter" })
    }

    @Test
    @Tag("R-COS-07")
    fun `tuning saves a species fit without overwriting other fits`(
        @org.junit.jupiter.api.io.TempDir root: java.nio.file.Path,
    ) {
        val tuning = CosmeticTuning(root)
        assertTrue(tuning.save("pack:bow", "horse", listOf("0", "1", "2", "2")))
        val fits = tuning.read()
        assertEquals(2.0, fits["pack:bow"]?.get("horse")?.scale)
        assertFalse("pack" in fits)
        assertTrue(tuning.save("bow", "horse", listOf("0", "1", "2", "1.5")))
        assertTrue(tuning.save("bow", "pony", listOf("1", "0", "0", "1")))
        assertFalse(tuning.save("bow", "horse", listOf("0", "NaN", "2", "1")))
        assertEquals(1.5, CosmeticTuning(root).read()["bow"]?.get("horse")?.scale)
        assertFalse(tuning.save("bow", "horse", listOf("0", "1", "2", "0")))
        assertFalse(tuning.save("bow", "horse", listOf("1")))
        val file = root.resolve("data/cosmetic-fits.properties")
        java.nio.file.Files
            .writeString(file, "bad=\\uXXXX")
        org.junit.jupiter.api.assertThrows<java.io.IOException> {
            tuning.save("bow", "horse", listOf("0", "1", "2", "1"))
        }
        assertEquals(
            "bad=\\uXXXX",
            java.nio.file.Files
                .readString(file),
        )
    }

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
                    stats: { armor: 4 }
                    animations: { run: flutter }
                    sounds: { walk: block.bell.use }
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
        assertEquals(4.0, saddle.effects.armor)
        assertEquals("flutter", saddle.effects.animations["run"])
        assertEquals("block.bell.use", saddle.effects.sounds["walk"])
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
