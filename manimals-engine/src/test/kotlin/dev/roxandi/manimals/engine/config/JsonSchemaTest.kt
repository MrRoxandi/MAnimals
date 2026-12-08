package dev.roxandi.manimals.engine.config

import dev.roxandi.manimals.testkit.GoldenFile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JsonSchemaTest {
    @Test
    fun `JSON Schema of the test schema — golden`() {
        val registry = testRegistry()
        registry.section(
            "reproduction",
            schema {
                optional("type", choice("eggs", "live"))
                optional("clutch", ValueType.INT)
                optional("cooldown", anyOf(ValueType.DURATION, schema { optional("male", ValueType.DURATION) }))
                optional("weight", ValueType.NUMBER)
                optional("litter", ValueType.NUMBER_RANGE)
                optional("wait", ValueType.DURATION_RANGE)
                optional("size", ValueType.DISTRIBUTION)
                optional("score", ValueType.FORMULA)
                optional("extra", AnyType)
            },
        )

        GoldenFile.assertMatches("schema/test-species.json", JsonSchema.generate(registry.root))
    }

    @Test
    fun `text in the schema — escaped`() {
        val quote = '"'
        val slash = '\\'
        val json = JsonSchema.generate(schema { optional("a$quote$slash\n", choice("\u0001")) })

        assertTrue("${quote}a$slash$quote$slash$slash${slash}u000a$quote" in json, json)
        assertTrue("$quote${slash}u0001$quote" in json, json)
    }

    @Test
    fun `patterns accept what the parser accepts`() {
        val good =
            mapOf(
                ValueType.DURATION to listOf("30s", "1.5m", "3gd", "20t", "0"),
                ValueType.RATE to listOf("4/h", "0.5/30s", "1e2/d"),
                ValueType.DENSITY to listOf("6/4b", "6/4.5b"),
                ValueType.NUMBER_RANGE to listOf("0.85..1.15", "-2..-1"),
                ValueType.DURATION_RANGE to listOf("20s..40s", "0..1d"),
                ValueType.DISTRIBUTION to listOf("normal(1.0, 0.1)", "weighted{a: 3, b: 1}"),
                ValueType.CHANCE to listOf("5%", "0.05"),
                ValueType.ID to listOf("minecraft:saddle", "craftengine:farm:egg"),
                ValueType.TAG to listOf("grain", "minecraft:logs"),
                ValueType.FORMULA to listOf("=0.3 + docility * 0.5"),
            )

        good.forEach { (type, values) ->
            val pattern = Regex(checkNotNull(JsonSchema.pattern(type)) { "$type" })
            values.forEach { assertTrue(pattern.containsMatchIn(it), "$type $it") }
        }
        assertEquals(null, JsonSchema.pattern(ValueType.TEXT))
    }
}
