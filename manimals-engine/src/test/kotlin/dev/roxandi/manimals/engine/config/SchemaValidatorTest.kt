package dev.roxandi.manimals.engine.config

import dev.roxandi.manimals.testkit.Fixtures
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Duration

class SchemaValidatorTest {
    private val diagnostics = mutableListOf<Diagnostic>()

    private fun validate(
        text: String,
        registry: SchemaRegistry = testRegistry(),
    ) = SchemaValidator(registry, diagnostics).validate(yaml(text))

    private fun check(
        type: SchemaType,
        value: String,
    ): List<Diagnostic> {
        val found = mutableListOf<Diagnostic>()
        val registry = SchemaRegistry { false }
        registry.section("key", type)
        SchemaValidator(registry, found).validate(yaml("key: $value"))
        return found
    }

    @Test
    @Tag("R-CFG-10")
    fun `unknown key — warning with the closest known key`() {
        val tree =
            validate(
                """
                body: { type: CHICKEN }
                needs:
                  hunger: { decey: 4/h }
                """,
            )

        val found = diagnostics.single()
        assertEquals(DiagnosticCode.UNKNOWN_KEY, found.code)
        assertEquals(Severity.WARNING, found.severity)
        assertEquals("did you mean \"decay\"?", found.hint)
        assertEquals(SourcePos("test.yml", 3, 13), found.source)
        // Kept: a warning changes nothing.
        assertEquals(mapOf("decey" to "4/h"), (plain(tree["needs"]) as Map<*, *>)["hunger"])
    }

    @Test
    @Tag("R-CFG-10")
    fun `unknown key far from every known one — no hint`() {
        validate("{ body: { type: BEE }, something_else: 1 }")

        assertEquals(listOf("MA-CFG-020"), diagnostics.codes())
        assertNull(diagnostics.single().hint)
    }

    @Test
    @Tag("R-CFG-10")
    fun `hint — only within two changes`() {
        assertEquals("decay", closest("dcy", listOf("decay")))
        assertEquals("decay", closest("deacy", listOf("diet", "decay")))
        assertNull(closest("dy", listOf("decay")))
        assertNull(closest("abcde", listOf("vwxyz")))
        assertNull(closest("x".repeat(100_000), listOf("decay")))
    }

    @Test
    @Tag("R-CFG-10")
    fun `wrong type — error at the value`() {
        validate(
            """
            body: { type: CHICKEN }
            needs:
              hunger: { decay: fast, diet: grain, light: yes }
              thirst: 3
            """,
        )

        assertEquals(List(4) { "MA-CFG-021" }, diagnostics.codes())
        assertEquals(SourcePos("test.yml", 3, 20), diagnostics.first().source)
    }

    @Test
    @Tag("R-CFG-10")
    fun `missing required key — error`() {
        validate("products: { egg: { every: 1d } }")

        assertEquals(listOf("MA-CFG-022", "MA-CFG-022"), diagnostics.codes())
        assertEquals(listOf("missing key \"item\"", "missing key \"body\""), diagnostics.map { it.message })
    }

    @Test
    @Tag("R-CFG-10")
    fun `every value type — accepts its example and refuses another`() {
        val cases =
            listOf(
                Triple(ValueType.TEXT, "5", "[a]"),
                Triple(ValueType.BOOL, "true", "yes"),
                Triple(ValueType.INT, "5", "5.5"),
                Triple(ValueType.INT, "-5", "0x1F"),
                Triple(ValueType.NUMBER, "0.5", "\"0.5\""),
                Triple(ValueType.NUMBER, "5", ".5"),
                Triple(ValueType.DURATION, "0", "5"),
                Triple(ValueType.RATE, "4/h", "4"),
                Triple(ValueType.DENSITY, "6/4b", "6/4"),
                Triple(ValueType.NUMBER_RANGE, "0.85..1.15", "2..1"),
                Triple(ValueType.DURATION_RANGE, "20s..40s", "30s"),
                Triple(ValueType.DISTRIBUTION, "normal(1.0, 0.1)", "normal"),
                Triple(ValueType.CHANCE, "5%", "2"),
                Triple(ValueType.ID, "minecraft:saddle", "saddle"),
                Triple(ValueType.TAG, "grain", "\"#grain\""),
                Triple(ValueType.FORMULA, "\"=1 + 2\"", "1"),
                Triple(choice("eggs", "live"), "eggs", "egg"),
                Triple(list(ValueType.INT), "[1, 2]", "{ a: 1 }"),
                Triple(map(ValueType.INT), "{ a: 1 }", "[1]"),
                Triple(map(ValueType.INT, key = ValueType.ID), "{ minecraft:egg: 1 }", "{ egg: 1 }"),
                Triple(anyOf(ValueType.DURATION, schema { optional("male", ValueType.DURATION) }), "1d", "[1d]"),
                Triple(anyOf(ValueType.DURATION, schema { optional("male", ValueType.DURATION) }), "{ male: 0 }", "x"),
                Triple(anyOf(ValueType.NUMBER, ValueType.FORMULA), "\"=docility\"", "docility"),
            )

        cases.forEach { (type, good, bad) ->
            assertEquals(emptyList<Diagnostic>(), check(type, good), "$type $good")
            assertEquals(listOf("MA-CFG-021"), check(type, bad).codes(), "$type $bad")
        }
        assertEquals(listOf("MA-CFG-021"), check(ValueType.TEXT, "~").codes())
        assertEquals(emptyList<Diagnostic>(), check(AnyType, "{ whatever: [1] }"))
    }

    @Test
    fun `choice and union messages — name what is expected`() {
        val found = check(choice("eggs", "live"), "egg").single()
        assertEquals("expected one of eggs, live, got \"egg\"", found.message)
        assertEquals("did you mean \"eggs\"?", found.hint)
        assertEquals(
            "expected a number or a formula starting with =, got \"x\"",
            check(anyOf(ValueType.NUMBER, ValueType.FORMULA), "x").single().message,
        )
    }

    @Test
    @Tag("R-CFG-11")
    fun `bridge section without its plugin — warning and the section is dropped`() {
        val tree = validate("{ body: { type: carrier }, worldguard: { require_flag: manimals-fly } }")

        val found = diagnostics.single()
        assertEquals(DiagnosticCode.MISSING_PLUGIN, found.code)
        assertEquals(Severity.WARNING, found.severity)
        assertEquals("\"worldguard\" needs the plugin WorldGuard", found.message)
        assertEquals(setOf("body"), tree.entries.keys)
    }

    @Test
    @Tag("R-CFG-11")
    fun `bridge provider without its plugin — the species loads without the rules that use it`() {
        val tree =
            validate(
                """
                body: { type: CHICKEN }
                products:
                  egg: { item: craftengine:farm:egg, every: 1d }
                  feather: { item: minecraft:feather }
                death_loot: roseloot:chicken
                """,
            )

        assertEquals(listOf("MA-CFG-030", "MA-CFG-030"), diagnostics.codes())
        assertEquals("\"craftengine:farm:egg\" needs the plugin CraftEngine", diagnostics.first().message)
        assertEquals(setOf("body", "products"), tree.entries.keys)
        // `item` is required, so the whole product is off, not only its item.
        assertEquals(mapOf("feather" to mapOf("item" to "minecraft:feather")), plain(tree["products"]))
    }

    @Test
    @Tag("R-CFG-11")
    fun `bridge words in lists, keys and required places`() {
        val registry = SchemaRegistry { false }
        registry.provider("craftengine", plugin = "CraftEngine")
        registry.section("items", list(ValueType.ID))
        registry.section("variants", map(ValueType.TEXT, key = ValueType.ID))
        registry.section("home", ValueType.ID, required = true)
        registry.section("season", ValueType.TEXT, required = true, plugin = "RealisticSeasons")

        val tree =
            validate(
                """
                items: [minecraft:saddle, craftengine:a:b]
                variants: { craftengine:a:b: red, minecraft:egg: white }
                home: craftengine:farm:beehive
                """,
                registry,
            )

        assertEquals(List(3) { "MA-CFG-030" }, diagnostics.codes())
        assertEquals(
            mapOf("items" to listOf("minecraft:saddle"), "variants" to mapOf("minecraft:egg" to "white")),
            plain(tree),
        )
    }

    @Test
    @Tag("R-CFG-11")
    fun `with the plugin installed — nothing is dropped`() {
        val tree =
            validate(
                "{ body: { type: BEE }, death_loot: roseloot:bee, worldguard: { require_flag: x } }",
                testRegistry("RoseLoot", "WorldGuard"),
            )

        assertEquals(emptyList<Diagnostic>(), diagnostics)
        assertEquals(setOf("body", "death_loot", "worldguard"), tree.entries.keys)
    }

    @Test
    fun `unknown provider — error with a hint`() {
        validate("{ body: { type: BEE }, death_loot: roselot:bee }")

        assertEquals(listOf("MA-CFG-021"), diagnostics.codes())
        assertEquals("did you mean \"roseloot\"?", diagnostics.single().hint)
    }

    @Test
    fun `config-version of the file — not an unknown key`() {
        validate("{ config-version: 1, body: { type: BEE } }")

        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `the same section registered twice — refused`() {
        val registry = testRegistry()
        assertThrows(IllegalArgumentException::class.java) { registry.section("body", ValueType.TEXT) }
        assertThrows(IllegalArgumentException::class.java) { registry.provider("minecraft") }
        assertThrows(IllegalArgumentException::class.java) {
            schema {
                optional("a", ValueType.TEXT)
                optional("a", ValueType.INT)
            }
        }
    }

    @Test
    fun `one huge value repeated by aliases — reported once and fast`() {
        val number = "9".repeat(500_000)
        val text = "a: &a x$number\nb: [${List(90_000) { "*a" }.joinToString()}]"
        val registry = SchemaRegistry { false }
        registry.section("a", ValueType.DURATION)
        registry.section("b", list(ValueType.DURATION))

        assertTimeoutPreemptively(Duration.ofSeconds(10)) { validate(text, registry) }

        assertEquals(listOf("MA-CFG-021"), diagnostics.codes())
    }

    @Test
    fun `example chicken — only warnings about missing bridges`() {
        val chicken = YamlLoader.load("species/chicken.yml", Fixtures.all().getValue("species/chicken.yml"))
        val registry = testRegistry()
        listOf("id", "model", "breeds", "genes", "personality", "reproduction", "taming", "drops")
            .forEach { registry.section(it, AnyType) }

        SchemaValidator(registry, diagnostics).validate(chicken.root as MapNode)

        // The egg and the loot table.
        assertEquals(listOf("MA-CFG-030", "MA-CFG-030"), diagnostics.codes())
    }
}
