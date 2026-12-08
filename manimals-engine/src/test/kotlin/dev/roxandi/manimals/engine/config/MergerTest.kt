package dev.roxandi.manimals.engine.config

import dev.roxandi.manimals.testkit.SeededRandom
import org.junit.jupiter.api.Assertions.assertEquals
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
    fun `a null with nothing inherited is kept, as it forbids something in cosmetics`() {
        assertEquals(mapOf("default" to null), merge("default: ~"))
        assertEquals(mapOf("default" to null), merge("default: ~", "default: ~"))
        assertEquals(mapOf("default" to listOf("a")), merge("default: ~", "default+: [a]"))
    }

    @Test
    fun `a multiplied number stays a number`() {
        fun times(
            old: String,
            factor: String,
        ): ScalarNode {
            val layers = listOf("a: $old", "a: '$factor'").map { Layer(LayerKind.SPECIES, yaml(it)) }
            return LayerStack.merge(layers, diagnostics)["a"] as ScalarNode
        }
        assertEquals("6" to ScalarType.INT, times("4", "*1.5").let { it.value to it.type })
        assertEquals("0.3" to ScalarType.FLOAT, times("0.1", "*3").let { it.value to it.type })
        assertEquals("60", times("40", "*1.5").value)
        assertEquals("3/30s", times("2/30s", "*1.5").value)
        assertEquals("*x", times("4", "*x").value)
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
                "a: text" to "a: '*2'",
                "a: 6/4b" to "a: '*2'",
                "a: 1d" to "a: '*2'",
                "a: 0x1A" to "a: '*2'",
                "a: 1e308" to "a: '*10'",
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
