package dev.roxandi.manimals.engine.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class PatchAndLayerTest {
    private val diagnostics = mutableListOf<Diagnostic>()

    private fun patch(
        pack: String,
        priority: Int,
        path: String,
        text: String,
    ) = PackPatch(pack, priority, path, yaml(text, "packs/$pack/patches/$path"))

    @Test
    @Tag("R-CFG-03")
    fun `layers apply in the order of the rule, whatever the order of the list`() {
        val kinds = LayerKind.entries - LayerKind.PRESET
        // Each layer sets its own key and the keys of all later kinds: the last one must win.
        val layers =
            kinds.mapIndexed { index, kind ->
                val keys = kinds.indices.drop(index).joinToString { "k$it: ${kind.name}" }
                Layer(kind, yaml("{ $keys, order+: [${kind.name}] }"))
            }
        val result = plain(LayerStack.merge(layers.reversed(), diagnostics)) as Map<*, *>
        assertEquals(listOf("DEFAULTS", "TEMPLATE", "SPECIES", "BREED", "WORLD"), result["order"])
        kinds.forEachIndexed { index, kind -> assertEquals(kind.name, result["k$index"]) }
        assertEquals(emptyMap<String, Any>(), plain(LayerStack.merge(emptyList(), diagnostics)))
    }

    @Test
    @Tag("R-CFG-03")
    fun `the preset multiplies what all other layers gave and adds nothing`() {
        val preset =
            """
            config-version: 1
            id: hardcore
            needs:
              hunger: { decay: '*1.5' }
              energy: { decay: '*2' }
            genes: { speed: '*2' }
            absent: '*2'
            """
        val layers =
            listOf(
                Layer(LayerKind.PRESET, yaml(preset, "presets/hardcore.yml")),
                Layer(LayerKind.TEMPLATE, yaml("needs: { hunger: { decay: 4/h }, thirst: { decay: 3/h } }")),
                Layer(LayerKind.WORLD, yaml("{ needs: { hunger: { decay: 2/h } }, genes: none }")),
            )
        val result = LayerStack.merge(layers, diagnostics)
        assertEquals(
            mapOf(
                "needs" to mapOf("hunger" to mapOf("decay" to "3/h"), "thirst" to mapOf("decay" to "3/h")),
                "genes" to "none",
            ),
            plain(result),
        )
        val decay = ((result["needs"] as MapNode)["hunger"] as MapNode)["decay"]
        assertEquals("presets/hardcore.yml", decay?.pos?.file)
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    @Tag("R-CFG-03")
    fun `a preset that does more than multiply is MA-CFG-021`() {
        val base = Layer(LayerKind.SPECIES, yaml("{ a: 1, b: text }"))
        listOf("a: 5", "a: [x]", "a: ~", "a+: [x]", "a!: { c: '*2' }", "b: '*2'", "c: { d: 5 }").forEach { text ->
            diagnostics.clear()
            val result = LayerStack.merge(listOf(base, Layer(LayerKind.PRESET, yaml(text))), diagnostics)
            assertEquals(listOf("MA-CFG-021"), diagnostics.codes(), text)
            assertEquals(mapOf("a" to "1", "b" to "text"), plain(result), text)
        }
    }

    @Test
    @Tag("R-CFG-08")
    fun `two packs patch one file in the order of priority`() {
        val patches =
            listOf(
                patch("strong", 10, "base/species/griffin.yml", "{ a: strong, list+: [strong] }"),
                patch("weak", 1, "base/species/griffin.yml", "{ a: weak, b: weak, list+: [weak] }"),
                // Equal priority: by the id of the pack.
                patch("zeta", 1, "base/species/griffin.yml", "{ list+: [zeta] }"),
                patch("other", 99, "base/species/horse.yml", "a: other"),
                patch("other", 99, "base/templates/griffin.yml", "a: template"),
            )
        val resolver =
            TemplateResolver(emptyMap(), "templates", PatchApplier(patches, diagnostics, noServerFiles), emptyMap())
        val file = yaml("{ a: file, b: file, list: [file] }")
        val resolved = checkNotNull(resolver.resolve("species", "base:griffin", file, diagnostics))
        val breed = Layer(LayerKind.BREED, yaml("b: breed"))
        assertEquals(
            mapOf("a" to "strong", "b" to "breed", "list" to listOf("file", "weak", "zeta", "strong")),
            plain(LayerStack.merge(resolved.layers + breed, diagnostics)),
        )
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    @Tag("R-CFG-08")
    fun `a patched template reaches its children and the child still wins`() {
        val patches =
            listOf(
                patch(
                    "mod",
                    0,
                    "base/templates/mount.yml",
                    "{ params: { speed: 3 }, a: patched, b: patched }",
                ),
            )
        val templates = mapOf("base:mount" to yaml("{ params: { speed: 1 }, a: t, speed: '${'$'}{speed}' }"))
        val resolver =
            TemplateResolver(templates, "templates", PatchApplier(patches, diagnostics, noServerFiles), emptyMap())
        val resolved =
            checkNotNull(resolver.resolve("species", "base:horse", yaml("{ extends: mount, b: own }"), diagnostics))
        assertEquals(
            mapOf("a" to "patched", "b" to "own", "speed" to "3"),
            plain(LayerStack.merge(resolved.layers, diagnostics)),
        )
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    @Tag("R-CFG-08")
    fun `a patch outside the format is refused`() {
        listOf(
            "base/griffin.yml",
            "../species/griffin.yml",
            "base/species/../../../x.yml",
            "base/species/griffin.txt",
        ).forEach { path ->
            diagnostics.clear()
            PatchApplier(listOf(patch("mod", 0, path, "a: 1")), diagnostics, noServerFiles)
            assertEquals(listOf("MA-CFG-021"), diagnostics.codes(), path)
            assertEquals("packs/mod/patches/$path", diagnostics.single().source.file)
        }
        diagnostics.clear()
        val applier =
            PatchApplier(
                listOf(patch("mod", 0, "base/species/x.yml", "{ extends: a, id: b, abstract: true, c: 1 }")),
                diagnostics,
                noServerFiles,
            )
        assertEquals(List(3) { "MA-CFG-021" }, diagnostics.codes())
        val layers = applier.apply("species", "base:x", Layer(LayerKind.SPECIES, yaml("{}")))
        assertEquals(mapOf("c" to "1"), plain(layers.last().tree))
    }

    @Test
    @Tag("R-CFG-08")
    fun `built-in and pack files can be patched, files of the server owner cannot`() {
        val origins =
            mapOf(
                "horse" to FileOrigin.BUILTIN,
                "mine" to FileOrigin.SERVER,
                "base:x" to FileOrigin.PACK,
            )
        val applier =
            PatchApplier(
                listOf("manimals/species/horse", "manimals/species/mine", "base/species/x", "base/species/gone")
                    .map { patch("mod", 0, "$it.yml", "a: patched") },
                diagnostics,
            ) { category, id -> origins[id].takeIf { category == "species" } }
        val resolver = TemplateResolver(emptyMap(), "templates", applier, emptyMap())

        fun value(id: String): Any? {
            val resolved = checkNotNull(resolver.resolve("species", id, yaml("a: own"), diagnostics))
            return (plain(LayerStack.merge(resolved.layers, diagnostics)) as Map<*, *>)["a"]
        }
        assertEquals("patched", value("horse"))
        assertEquals("patched", value("base:x"))
        assertEquals("own", value("mine"))
        assertEquals(emptyList<Diagnostic>(), diagnostics)

        val skipped = applier.skippedPatches()
        assertEquals(List(2) { "MA-CFG-041" }, skipped.codes())
        assertEquals(Severity.WARNING, skipped.first().severity)
        assertEquals(
            listOf("manimals/species/mine.yml", "base/species/gone.yml"),
            skipped.map { it.source.file.removePrefix("packs/mod/patches/") },
        )
    }

    @Test
    @Tag("R-CFG-08")
    fun `a patch may declare a parameter it uses, an unused new one is warned about`() {
        val patches =
            listOf(patch("mod", 0, "manimals/species/x.yml", "{ params: { own: 1, typo: 2 }, b: '${'$'}{own}' }"))
        val resolver =
            TemplateResolver(emptyMap(), "templates", PatchApplier(patches, diagnostics, noServerFiles), emptyMap())
        checkNotNull(resolver.resolve("species", "x", yaml("a: 1"), diagnostics))
        assertEquals(listOf("MA-CFG-012"), diagnostics.codes())
        assertEquals("packs/mod/patches/manimals/species/x.yml", diagnostics.single().source.file)
    }
}
