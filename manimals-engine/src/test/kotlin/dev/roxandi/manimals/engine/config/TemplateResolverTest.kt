package dev.roxandi.manimals.engine.config

import dev.roxandi.manimals.testkit.Fixtures
import dev.roxandi.manimals.testkit.GoldenFile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration

class TemplateResolverTest {
    private val diagnostics = mutableListOf<Diagnostic>()

    private fun resolver(
        templates: Map<String, String>,
        constants: String = "{}",
        patches: List<PackPatch> = emptyList(),
    ) = TemplateResolver(
        templates.mapValues { (id, text) -> yaml(text, "templates/$id.yml") },
        "templates",
        PatchApplier(patches, diagnostics, noServerFiles),
        yaml(constants, "config.yml").entries.mapValues { it.value.value },
    )

    private fun resolve(
        file: String,
        templates: Map<String, String> = emptyMap(),
        constants: String = "{}",
        id: String = "test",
        category: String = "species",
    ): Resolved? = resolver(templates, constants).resolve(category, id, yaml(file, "$category/$id.yml"), diagnostics)

    private fun tree(
        file: String,
        templates: Map<String, String> = emptyMap(),
        constants: String = "{}",
        id: String = "test",
    ): Any? {
        val resolved = resolve(file, templates, constants, id)
        assertEquals(emptyList<Diagnostic>(), diagnostics)
        return plain(LayerStack.merge(checkNotNull(resolved).layers, diagnostics))
    }

    private fun failure(
        file: String,
        templates: Map<String, String> = emptyMap(),
        constants: String = "{}",
        code: String = "MA-CFG-021",
    ): Diagnostic {
        diagnostics.clear()
        assertNull(resolve(file, templates, constants), file)
        assertEquals(listOf(code), diagnostics.codes(), "$file: $diagnostics")
        return diagnostics.single()
    }

    @Test
    @Tag("R-CFG-04")
    fun `templates apply from left to right, then the file`() {
        val templates =
            mapOf(
                "root" to "{ a: root, b: root, c: root, d: root, list: [root] }",
                "left" to "{ extends: root, b: left, c: left, d: left, list+: [left] }",
                "right" to "{ extends: [root], c: right, d: right, list+: [right] }",
            )
        assertEquals(
            mapOf(
                "a" to "root",
                "b" to "left",
                "c" to "right",
                "d" to "file",
                "list" to listOf("root", "left", "right"),
            ),
            tree("{ extends: [left, right], d: file }", templates),
        )
    }

    @Test
    @Tag("R-CFG-04")
    fun `a cycle is MA-CFG-010 with its path`() {
        val templates = mapOf("a" to "extends: b", "b" to "extends: c", "c" to "extends: a")
        val cycle = failure("extends: a", templates, code = "MA-CFG-010")
        assertEquals("extends cycle: a -> b -> c -> a", cycle.message)
        assertEquals(SourcePos("templates/c.yml", 1, 10), cycle.source)

        diagnostics.clear()
        assertNull(resolve("extends: b", templates, id = "a", category = "templates"))
        assertEquals("extends cycle: a -> b -> c -> a", diagnostics.single().message)
    }

    @Test
    @Tag("R-CFG-04")
    fun `a species may have the name of a template it extends`() {
        assertEquals(mapOf("a" to "1"), tree("extends: horse", mapOf("horse" to "a: 1"), id = "horse"))
    }

    @Test
    @Tag("R-CFG-04")
    fun `a pack file looks for a template in its pack first`() {
        val templates = mapOf("p:base" to "a: pack", "base" to "{ a: server, b: 1 }", "other" to "c: 1")
        assertEquals(mapOf("a" to "pack", "c" to "1"), tree("extends: [base, other]", templates, id = "p:x"))
        assertEquals(mapOf("a" to "server", "b" to "1"), tree("extends: base", templates))
        assertEquals(mapOf("a" to "pack"), tree("extends: p:base", templates))
    }

    @Test
    @Tag("R-CFG-04")
    fun `a wrong or unknown template is MA-CFG-021 at the name`() {
        assertEquals(SourcePos("species/test.yml", 1, 14), failure("extends: [a, ungulate]", mapOf("a" to "{}")).source)
        failure("extends: ../../server")
        failure("extends: { a: 1 }")
        failure("extends: [[a]]")
        failure("extends: ~")
    }

    @Test
    @Tag("R-CFG-04")
    fun `a very long chain is refused and a wide one is applied once per template`() {
        val chain = (0..10_000).associate { "t$it" to "extends: t${it + 1}" }
        assertTimeoutPreemptively(Duration.ofSeconds(10)) { failure("extends: t0", chain) }

        diagnostics.clear()
        // Each level names the level below twice: 2^40 applications without remembering them.
        val diamond = (1..40).associate { "t$it" to "{ extends: [t${it - 1}, t${it - 1}], list+: [$it] }" }
        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            val result = tree("extends: t40", diamond + ("t0" to "list: [0]"))
            assertEquals(mapOf("list" to (0..40).map { "$it" }), result)
        }
    }

    @Test
    @Tag("R-CFG-05")
    fun `abstract belongs to the file itself and is not inherited`() {
        val templates = mapOf("bird" to "{ abstract: true, id: bird, a: 1 }")
        val child = checkNotNull(resolve("extends: bird", templates))
        assertEquals(false, child.abstract)
        assertEquals(mapOf("a" to "1"), plain(LayerStack.merge(child.layers, diagnostics)))
        assertEquals(true, resolve("abstract: True")?.abstract)
        assertEquals(false, resolve("abstract: false")?.abstract)
        assertEquals(emptyList<Diagnostic>(), diagnostics)
        failure("abstract: yes")
    }

    @Test
    @Tag("R-CFG-06")
    fun `a child sets the parameters of its templates`() {
        val templates =
            mapOf(
                "bird" to
                    """
                    params: { item: minecraft:egg, every: 1d, blocks: [grass], speed: 1.0, wait: 20s..40s }
                    product: { item: '${'$'}{item}', every: '${'$'}{every}' }
                    goal: graze{blocks=${'$'}{blocks}, speed=${'$'}{speed}} ?block in ${'$'}{blocks}
                    blocks: ${'$'}{blocks}
                    speed: ${'$'}{speed}
                    after: ${'$'}{wait} -> doze
                    """,
            )
        assertEquals(
            mapOf(
                "product" to mapOf("item" to "craftengine:farm:egg", "every" to "1d"),
                "goal" to "graze{blocks=[a, b], speed=1.0} ?block in [a, b]",
                "blocks" to listOf("a", "b"),
                "speed" to "1.0",
                "after" to "20s..40s -> doze",
            ),
            tree("{ extends: bird, params: { item: 'craftengine:farm:egg', blocks: [a, b] } }", templates),
        )
    }

    @Test
    @Tag("R-CFG-06")
    fun `parameters are used by the file that declares them, before merge operators`() {
        val file =
            """
            extends: base
            params: { factor: 2, extra: [c] }
            n: '*${'$'}{factor}'
            list+: '${'$'}{extra}'
            """
        assertEquals(mapOf("n" to "8", "list" to listOf("a", "c")), tree(file, mapOf("base" to "{ n: 4, list: [a] }")))
    }

    @Test
    @Tag("R-CFG-06")
    fun `constants fill what is not a parameter`() {
        val constants = "{ a: 1, b: constant, nested: '${'$'}{a}' }"
        assertEquals(
            mapOf("x" to "1", "y" to "param", "z" to "n=1"),
            tree("{ params: { b: param }, x: '${'$'}{a}', y: '${'$'}{b}', z: 'n=${'$'}{a}' }", constants = constants),
        )
        failure("x: '${'$'}{nested}'", constants = constants)
    }

    @Test
    @Tag("R-CFG-06")
    fun `an unknown reference is MA-CFG-011 at the value`() {
        val unknown = failure("a: 1\nb: ${'$'}{egg}", code = "MA-CFG-011")
        assertEquals(SourcePos("species/test.yml", 2, 4), unknown.source)
        failure("b: 'x ${'$'}{ egg }'", code = "MA-CFG-011")
        diagnostics.clear()
        assertEquals(mapOf("b" to "cost ${'$'}5 ${'$'}{"), tree("b: 'cost ${'$'}5 ${'$'}{'"))
    }

    @Test
    @Tag("R-CFG-06")
    fun `a parameter keeps the type of its default`() {
        val accepted =
            listOf(
                "1d" to "30s",
                "1d" to "0",
                "0" to "3d",
                "0" to "5",
                "4/h" to "2/s",
                "6/4b" to "1/2b",
                "20s..40s" to "1m..2m",
                "0.5..1" to "2..3",
                "0.05" to "5%",
                "5%" to "0.1",
                "1" to "2.5",
                "true" to "false",
                "minecraft:egg" to "craftengine:farm:egg",
                "text" to "5",
                "text" to "minecraft:egg",
                "'=1 + 2'" to "'=docility'",
                "[a]" to "[]",
                "{ a: 1 }" to "{}",
                "~" to "5",
            )
        val wrong =
            listOf(
                "1d" to "soon",
                "1d" to "5",
                "4/h" to "4",
                "1" to "text",
                "1" to "'2'",
                "true" to "1",
                "minecraft:egg" to "egg",
                "text" to "[a]",
                "text" to "~",
                "[a]" to "a",
                "{ a: 1 }" to "[a]",
                "20s..40s" to "20s",
            )

        fun file(value: String) = "extends: base\nparams: { p: $value }"
        accepted.forEach { (default, value) ->
            diagnostics.clear()
            resolve(file(value), mapOf("base" to "params: { p: $default }"))
            assertEquals(emptyList<Diagnostic>(), diagnostics, "$default <- $value")
        }
        wrong.forEach { (default, value) ->
            val error = failure(file(value), mapOf("base" to "params: { p: $default }"))
            assertEquals("species/test.yml" to 2, error.source.file to error.source.line, "$default <- $value")
        }
    }

    @Test
    @Tag("R-CFG-06")
    fun `wrong parameter declarations are refused`() {
        failure("params: [a]")
        failure("params: { 'a b': 1 }")
        failure("params: { a: 1, b: '${'$'}{a}' }")
        failure("params: { b: [x, { c: '${'$'}{a}' }] }")
        failure("{ params: { m: { a: 1 } }, x: 'in ${'$'}{m}' }")
        failure("{ params: { m: [[a]] }, x: 'in ${'$'}{m}' }")
        failure("{ params: { m: ~ }, x: 'in ${'$'}{m}' }")
    }

    @Test
    @Tag("R-CFG-06")
    fun `a parameter that only a child declares and nobody uses is the warning MA-CFG-012`() {
        val base = mapOf("base" to "{ params: { egg_item: 'a:egg' }, item: '${'$'}{egg_item}' }")
        val resolved = resolve("extends: base\nparams: { egg_itme: 'a:duck_egg' }", base)
        assertEquals(mapOf("item" to "a:egg"), plain(LayerStack.merge(checkNotNull(resolved).layers, diagnostics)))
        assertEquals(listOf("MA-CFG-012"), diagnostics.codes())
        assertEquals(Severity.WARNING, diagnostics.single().severity)
        assertEquals(SourcePos("species/test.yml", 2, 11), diagnostics.single().source)

        // A template in the middle of a chain is a child too.
        diagnostics.clear()
        resolve("extends: mid", base + ("mid" to "{ extends: base, params: { lost: 1 } }"))
        assertEquals("templates/mid.yml", diagnostics.single().source.file)
    }

    @Test
    @Tag("R-CFG-06")
    fun `parameters of a file for its own use are not warned about`() {
        val base = mapOf("base" to "{ a: '${'$'}{from_child}', params: { known: 1 } }")
        val files =
            listOf(
                // Used by the file itself, also inside a longer string and in a value that is overridden later.
                "{ extends: base, params: { from_child: 1, own: 2, part: x }, b: '${'$'}{own}', c: 'in ${'$'}{part}' }",
                // Used only by the template, which leaves it to the child.
                "{ extends: base, params: { from_child: 1 } }",
                // An abstract file may declare what its children will use.
                "{ extends: base, abstract: true, params: { from_child: 1, later: 2 } }",
            )
        files.forEach { assertTrue(resolve(it, base) != null, it) }
        // Without templates there is nothing a name could be a misspelling of.
        resolve("params: { unused: 1 }")
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    @Tag("R-CFG-06")
    fun `substitutions that blow up are refused quickly`() {
        val long = "x".repeat(10_000)
        val text = "params: { a: $long }\nb: '${"\${a}".repeat(10_000)}'"
        val big = (1..5_000).joinToString(", ")
        val nodes = "params: { a: [$big] }\nb: [${List(5_000) { "'\${a}'" }.joinToString()}]"
        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertEquals(2, failure(text).source.line)
            assertEquals(2, failure(nodes).source.line)
        }
    }

    @Test
    @Tag("R-CFG-06")
    fun `the duck example inherits the farm bird`() = assertExample("duck", "farm_bird")

    @Test
    @Tag("R-CFG-04")
    fun `the horse example inherits the ungulate`() = assertExample("horse", "ungulate")

    /** The merged example with the source of every value. */
    private fun assertExample(
        species: String,
        template: String,
    ) {
        val fixtures = Fixtures.all()

        fun load(name: String) = yaml(fixtures.getValue(name), name)
        val resolver =
            TemplateResolver(
                mapOf(template to load("templates/$template.yml")),
                "templates",
                PatchApplier(emptyList(), diagnostics, noServerFiles),
                emptyMap(),
            )
        val resolved = checkNotNull(resolver.resolve("species", species, load("species/$species.yml"), diagnostics))
        assertEquals(false, resolved.abstract)
        val tree = LayerStack.merge(resolved.layers, diagnostics)
        assertEquals(emptyList<Diagnostic>(), diagnostics)
        GoldenFile.assertMatches("$species.txt", dump(tree, ""))
    }

    @Test
    @Tag("R-CFG-06")
    fun `the grazer example resolves with its own parameters`() {
        val fixtures = Fixtures.all()
        val grazer = yaml(fixtures.getValue("behaviors/grazer.yml"))
        val resolved = resolver(mapOf("base/animal" to "{}")).resolve("behaviors", "grazer", grazer, diagnostics)
        val text = dump(LayerStack.merge(checkNotNull(resolved).layers, diagnostics), "")
        assertEquals(emptyList<Diagnostic>(), diagnostics)
        assertTrue("?block_below in [grass_block]" in text)
        assertTrue("goal: graze{blocks=[grass_block]}" in text)
    }

    /** Every value with the file and the line it comes from, which is what `inspect --source` shows. */
    private fun dump(
        node: RawNode,
        indent: String,
    ): String {
        val entries =
            when (node) {
                is MapNode -> node.entries.map { "${it.key}:" to it.value.value }
                is ListNode -> node.items.map { "-" to it }
                is ScalarNode -> error("a scalar has no entries")
            }
        return entries.joinToString("") { (label, value) ->
            if (value is ScalarNode) {
                "$indent$label ${value.value}  # ${value.pos}\n"
            } else {
                "$indent$label\n" + dump(value, "$indent  ")
            }
        }
    }
}
