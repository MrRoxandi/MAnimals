package dev.roxandi.manimals.engine.config

import dev.roxandi.manimals.testkit.Fixtures
import dev.roxandi.manimals.testkit.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration

@Tag("R-CFG-07")
class MergerTest {
    private val diagnostics = mutableListOf<Diagnostic>()

    private fun merge(vararg layers: String): Any? {
        val trees = layers.map { Layer(LayerKind.SPECIES, yaml(it)) }
        return plain(LayerStack.merge(trees, diagnostics))
    }

    @Test
    fun `every operator gives the result of the table`() {
        val base = "{ diet: [grain, seeds], needs: { hunger: { decay: 4/h }, thirst: { decay: 3 } } }"
        val needs = mapOf("hunger" to mapOf("decay" to "4/h"), "thirst" to mapOf("decay" to "3"))
        val diet = listOf("grain", "seeds")

        fun expect(
            patch: String,
            newDiet: Any? = diet,
            newNeeds: Any? = needs,
        ) {
            val expected = mapOf("diet" to newDiet, "needs" to newNeeds).filterValues { it != null }
            assertEquals(expected, merge(base, patch), patch)
        }
        expect("diet: [grain]", newDiet = listOf("grain"))
        expect("diet+: [berries]", newDiet = diet + "berries")
        expect("diet-: [seeds, absent]", newDiet = listOf("grain"))
        expect("needs!: { mood: 1 }", newNeeds = mapOf("mood" to "1"))
        expect("needs: { thirst: ~ }", newNeeds = needs - "thirst")
        expect("diet: ~", newDiet = null)
        expect("diet!: ~", newDiet = null)
        expect("diet!: [a]", newDiet = listOf("a"))
        expect(
            "needs: { hunger: { decay: '*1.5' }, thirst: { decay: '*0.5' } }",
            newNeeds = mapOf("hunger" to mapOf("decay" to "6/h"), "thirst" to mapOf("decay" to "1.5")),
        )
        // Maps are merged deeply; a new key stays next to the old ones.
        expect(
            "needs: { hunger: { diet: [a] } }",
            newNeeds =
                needs + ("hunger" to mapOf("decay" to "4/h", "diet" to listOf("a"))),
        )
        // A scalar replaces a map and the other way round.
        expect("needs: none", newNeeds = "none")
        expect("diet: { a: 1 }", newDiet = mapOf("a" to "1"))
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `an operator with nothing inherited still leaves a clean key`() {
        assertEquals(
            mapOf("a" to listOf("x"), "c" to mapOf("d" to listOf("y")), "e" to mapOf("f" to listOf("z"))),
            merge("{ a+: [x], b-: [x], c: { d+: [y] }, e!: { f+: [z] } }"),
        )
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `removal compares values, also of maps, lists and nulls`() {
        assertEquals(
            mapOf("a" to listOf(mapOf("m" to "2"), listOf("y"))),
            merge("a: [{ m: 1 }, { m: 2 }, [x], [y], ~]", "a-: [{ m: '1' }, [x], null]"),
        )
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `a null removes the key, also with nothing to remove`() {
        assertEquals(mapOf("a" to emptyMap<String, Any>()), merge("{ a: { b: ~ }, c: ~ }"))
        assertEquals(emptyMap<String, Any>(), merge("default: ~", "default: ~"))
        assertEquals(mapOf("default" to listOf("a")), merge("default: ~", "default+: [a]"))
        // `render` is special only in cosmetics.
        assertEquals(
            mapOf("render" to emptyMap<String, Any>()),
            merge("render: { default: x }", "render: { default: ~ }"),
        )
    }

    @Test
    @Tag("R-COS-04")
    fun `in the render section of a cosmetic a null stays, also over an inherited render`() {
        fun cosmetic(vararg layers: String): Any? {
            val trees = layers.map { Layer(LayerKind.SPECIES, yaml(it)) }
            return plain(LayerStack.merge(trees, diagnostics, cosmetic = true))
        }
        val base = "{ slot: saddle, render: { default: { mode: part }, species: { camel: { mode: part } } } }"
        assertEquals(
            mapOf("render" to mapOf("default" to null, "species" to mapOf("camel" to null, "pig" to null))),
            cosmetic(base, "{ slot: ~, render: { default: ~, species: { camel: ~, pig: ~ } } }"),
        )
        assertEquals(
            mapOf("render" to mapOf("species" to mapOf("camel" to null))),
            cosmetic("render: { species: { camel: x } }", "render!: { species: { camel: ~ } }"),
        )
        // A later layer may allow it again, and only the top `render` is the render section.
        assertEquals(
            mapOf("render" to mapOf("default" to mapOf("mode" to "part")), "other" to emptyMap<String, Any>()),
            cosmetic("render: { default: ~ }", "{ render: { default: { mode: part } }, other: { render: ~ } }"),
        )
        val saddle = yaml(Fixtures.all().getValue("cosmetics/saddle_leather.yml"))
        val merged = LayerStack.merge(listOf(Layer(LayerKind.SPECIES, saddle)), diagnostics, cosmetic = true)
        assertTrue("default" in (merged["render"] as MapNode).entries)
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `everything that can be multiplied is multiplied`() {
        fun times(
            old: String,
            factor: String,
        ): ScalarNode {
            val layers = listOf("a: $old", "a: '$factor'").map { Layer(LayerKind.SPECIES, yaml(it)) }
            return LayerStack.merge(layers, diagnostics)["a"] as ScalarNode
        }
        assertEquals("6" to ScalarType.INT, times("4", "*1.5").let { it.value to it.type })
        assertEquals("0.3" to ScalarType.FLOAT, times("0.1", "*3").let { it.value to it.type })
        val table =
            listOf(
                Triple("40", "*1.5", "60"),
                Triple("2/30s", "*1.5", "3/30s"),
                Triple("4/h", "*1.5", "6/h"),
                Triple("6/4b", "*1.5", "9/4b"),
                Triple("1d", "*1.5", "36h"),
                Triple("1gd", "*2", "2gd"),
                // The shortest text of the same duration.
                Triple("3gd", "*2", "2h"),
                Triple("30s", "*0.5", "15s"),
                Triple("30s", "*0", "0t"),
                Triple("0.85..1.15", "*2", "1.7..2.3"),
                Triple("-2..4", "*0.5", "-1..2"),
                Triple("20s..40s", "*1.5", "30s..1m"),
                Triple("5%", "*1.5", "7.5%"),
                Triple("50%", "*2", "100%"),
                Triple("4", "*x", "*x"),
            )
        table.forEach { (old, factor, expected) -> assertEquals(expected, times(old, factor).value, "$old $factor") }
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `a wrong use of an operator is MA-CFG-021 at the patching value`() {
        val wrong =
            listOf(
                "a: 1" to "a+: [x]",
                "a: 1" to "a-: [x]",
                "a: [x]" to "a+: y",
                "a: [x]" to "a-: y",
                "a: [x]" to "a+: ~",
                "a: [x]" to "a: '*2'",
                "a: { b: 1 }" to "a: '*2'",
                "a: text" to "a: '*2'",
                "a: true" to "a: '*2'",
                "a: minecraft:egg" to "a: '*2'",
                "a: '=docility'" to "a: '*2'",
                "a: normal(1, 0.1)" to "a: '*2'",
                "a: 0x1A" to "a: '*2'",
                "a: 1e308" to "a: '*10'",
                // Not a whole number of ticks.
                "a: 1t" to "a: '*1.5'",
                "a: 20t..30t" to "a: '*1.05'",
                "a: 100000000000d" to "a: '*1000000000'",
                // More than a certain chance.
                "a: 60%" to "a: '*2'",
                "b: 1" to "a: '*2'",
            )
        wrong.forEach { (base, patch) ->
            diagnostics.clear()
            merge(base, patch)
            assertEquals(listOf("MA-CFG-021"), diagnostics.codes(), "$base then $patch")
            assertEquals(1, diagnostics.single().source.line)
        }
    }

    @Test
    fun `removing from a huge list does not hang`() {
        val list = (1..40_000).joinToString(", ", "[", "]")
        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertEquals(mapOf("a" to emptyList<Any>()), merge("a: $list", "a-: $list"))
        }
    }

    @Test
    fun `merging independent keys does not depend on the order`() {
        val random = SeededRandom(5)
        repeat(100) {
            val keys = (0..8).map { "k$it" }

            fun layer(own: List<String>) = "{ " + own.joinToString { "$it: { v: ${random.nextInt(100)} }" } + " }"
            val split = keys.partition { random.nextInt(2) == 0 }
            val base = "{ base: 1 }"
            val first = layer(split.first)
            val second = layer(split.second)

            @Suppress("UNCHECKED_CAST")
            val straight = merge(base, first, second) as Map<String, Any?>
            assertEquals(straight, merge(base, second, first))
        }
    }
}
