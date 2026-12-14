package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Density
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.Rate
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.ScalarType
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.config.ValueType
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.manimals.engine.expr.testRegistry
import dev.roxandi.manimals.testkit.VirtualClock
import dev.roxandi.quill.core.value.Distribution
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextAndActionsTest {
    private val at = SourcePos("f.yml", 1, 1)

    private fun parser(
        diagnostics: MutableList<Diagnostic>,
        hasPlugin: (String) -> Boolean = { false },
    ): ActionParser =
        ActionParser(
            diagnostics,
            behaviorRegistries(hasPlugin),
            ExpressionCompiler(testRegistry(), VirtualClock()) {},
            ValueParser(diagnostics),
        )

    @Test
    fun `conditions with quotes and brackets keep the delay apart`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = parser(diagnostics)
        val parsed =
            parser.actions(
                behaviorYaml(
                    """
                    items:
                      - sound{s=entity.horse.angry} ?near(#predator, 2) ~1s
                      - sound{s=entity.horse.angry} ?mood in [calm, fear] ~2s
                      - emotion{type=fear} ?night | sheltered ~3s
                      - sound{s=entity.horse.angry} ?(night | sheltered) & !ridden ~1s
                      - sound{s=entity.horse.angry} ?mood in ['calm'] ~1s
                      - sound{s=entity.horse.angry} ?mood in ['a~b'] ~1s
                    """,
                )["items"],
            )
        assertEquals(emptyList<Diagnostic>(), diagnostics)
        assertEquals(listOf(Ticks(20), Ticks(40), Ticks(60), Ticks(20), Ticks(20), Ticks(20)), parsed.map { it.delay })
    }

    @Test
    fun `lists and any values that are not single values`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = parser(diagnostics)
        val parsed =
            parser.actions(
                behaviorYaml(
                    """
                    items:
                      - mechanic: typed
                        list: [a, { b: 1 }]
                      - mechanic: free
                        value: { a: 1 }
                      - mechanic: free
                        value: ~
                      - mechanic: typed
                        list: []
                    """,
                )["items"],
            )
        assertEquals(4, parsed.size)
        assertEquals(emptyList<Any>(), parsed[3].mechanic.args["list"])
        assertEquals(listOf("QL-CFG-021"), diagnostics.map { it.code.id })
    }

    @Test
    fun `a target without a sign and a mechanic of a present plugin`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = parser(diagnostics) { it == "RealisticSeasons" }
        val parsed =
            parser.actions(
                behaviorYaml(
                    """
                    items:
                      - mechanic: sound
                        s: entity.horse.angry
                        target: 'herd{r=1}'
                      - mechanic: seasonal
                        type: winter
                        target: self
                    """,
                )["items"],
            )
        assertEquals(emptyList<Diagnostic>(), diagnostics)
        assertEquals(mapOf("r" to 1.0), parsed[0].targeter!!.args)
        assertEquals("seasonal", parsed[1].mechanic.name)
    }

    @Test
    fun `all argument types are read`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val action =
            checkNotNull(
                parser(diagnostics)
                    .actions(
                        behaviorYaml(
                            """
                        items:
                          - typed{rate=2/s, density=6/4b, range=0.1..0.2, time=1s..2s, dist=normal(1,0.1), chance=5%, item=minecraft:saddle, tag=#predator, formula='=1+2', flag=true, count=3, num=2.5, list=[a, b]}
                        """,
                        )["items"],
                    ).single(),
            )
        assertEquals(emptyList<Diagnostic>(), diagnostics)
        val args = action.mechanic.args
        assertEquals(Rate(2.0, Ticks(20)), args["rate"])
        assertEquals(Density(6.0, 4.0), args["density"])
        assertEquals(ValueRange(0.1, 0.2), args["range"])
        assertEquals(ValueRange(Ticks(20), Ticks(40)), args["time"])
        assertEquals(Distribution.Normal(1.0, 0.1), args["dist"])
        assertEquals(0.05, args["chance"])
        assertEquals("minecraft:saddle", args["item"])
        assertEquals("predator", args["tag"])
        assertEquals("1+2", args["formula"])
        assertEquals(true, args["flag"])
        assertEquals(3L, args["count"])
        assertEquals(2.5, args["num"])
        assertEquals(listOf("a", "b"), args["list"])
    }

    @Test
    fun `wrong values of every argument type are errors`() {
        val cases =
            listOf(
                "rate=x" to "QL-CFG-021",
                "density=x" to "QL-CFG-021",
                "range=x" to "QL-CFG-021",
                "time=x" to "QL-CFG-021",
                "dist=x" to "QL-CFG-021",
                "chance=2" to "QL-CFG-021",
                "item=egg" to "QL-CFG-021",
                "tag=#bad tag" to "QL-CFG-021",
                "formula=1+2" to "QL-CFG-021",
                "flag=maybe" to "QL-CFG-021",
                "count=1.5" to "QL-CFG-021",
                "num=x" to "QL-CFG-021",
            )
        cases.forEach { (arg, code) ->
            val diagnostics = mutableListOf<Diagnostic>()
            assertNotNull(parser(diagnostics).actions(behaviorYaml("items:\n  - typed{$arg}")["items"]))
            assertEquals(listOf(code), diagnostics.map { it.code.id }, arg)
        }
    }

    @Test
    fun `a choice and any value`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = parser(diagnostics)
        val ok = checkNotNull(parser.actions(behaviorYaml("items:\n  - mode{mode=soft}")["items"]).single())
        assertEquals(mapOf("mode" to "soft"), ok.mechanic.args)

        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - mode{mode=medium}")["items"])
        assertEquals(listOf("QL-CFG-021"), diagnostics.map { it.code.id })
        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - free{value=x}")["items"])
        assertEquals(emptyList<String>(), diagnostics.map { it.code.id })
        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - nested{cfg=x}")["items"])
        assertEquals(emptyList<String>(), diagnostics.map { it.code.id })
        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - free{other=x}")["items"])
        assertEquals(listOf("QL-CFG-020"), diagnostics.map { it.code.id })

        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - mechanic: mode\n    mode: [a]")["items"])
        assertEquals(listOf("QL-CFG-021"), diagnostics.map { it.code.id })

        diagnostics.clear()
        val nested =
            checkNotNull(parser.actions(behaviorYaml("items:\n  - mechanic: nested\n    cfg: [a]")["items"]).single())
        assertTrue(nested.mechanic.args.isEmpty())
        assertEquals(emptyList<String>(), diagnostics.map { it.code.id })
    }

    @Test
    fun `long action errors`() {
        val cases =
            listOf(
                "items:\n  - { s: x }" to "MA-CFG-022",
                "items:\n  - { mechanic: [a], s: x }" to "QL-CFG-021",
                "items:\n  - { mechanic: soumd, s: x }" to "MA-BHV-011",
                "items:\n  - { mechanic: sound, s: x, target: [a] }" to "QL-CFG-021",
                "items:\n  - { mechanic: sound, s: x, target: 'self extra' }" to "QL-CFG-021",
                "items:\n  - { mechanic: sound, s: x, if: [a] }" to "QL-CFG-021",
                "items:\n  - { mechanic: sound, s: x, delay: soon }" to "QL-CFG-021",
            )
        cases.forEach { (text, code) ->
            val diagnostics = mutableListOf<Diagnostic>()
            val parser = parser(diagnostics)
            parser.actions(behaviorYaml(text)["items"])
            assertEquals(listOf(code), diagnostics.map { it.code.id }, text)
        }
    }

    @Test
    fun `an event outside an action is read or refused`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = parser(diagnostics)
        assertNull(parser.event(behaviorYaml("on: [a]")["on"]!!))
        assertEquals(listOf("QL-CFG-021"), diagnostics.map { it.code.id })
        diagnostics.clear()
        assertNull(parser.event(behaviorYaml("on: damaged extra")["on"]!!))
        assertEquals(listOf("QL-CFG-021"), diagnostics.map { it.code.id })
        diagnostics.clear()
        assertEquals("damaged", parser.event(behaviorYaml("on: damaged")["on"]!!)!!.name)
    }

    @Test
    fun `a loose word is read or refused`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = parser(diagnostics)
        val graze = checkNotNull(parser.loose(behaviorYaml("goal: graze")["goal"]!!))
        assertTrue(graze.args.isEmpty())
        assertEquals(
            listOf("a", "b"),
            parser.loose(behaviorYaml("goal: graze{blocks=[a, b]}")["goal"]!!)!!.args["blocks"],
        )
        assertNull(parser.loose(behaviorYaml("goal: [a]")["goal"]!!))
        assertNull(parser.loose(behaviorYaml("goal: graze{a}")["goal"]!!))
        assertNull(parser.loose(behaviorYaml("goal: graze{blocks=[a]} extra")["goal"]!!))
        assertEquals(3, diagnostics.map { it.code.id }.count { it == "QL-CFG-021" })
    }

    @Test
    fun `a list argument is read from a list node or refused from a map`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = parser(diagnostics)
        val action =
            checkNotNull(
                parser
                    .actions(
                        behaviorYaml(
                            """
                        items:
                          - mechanic: typed
                            list: [a, b]
                        """,
                        )["items"],
                    ).single(),
            )
        assertEquals(listOf("a", "b"), action.mechanic.args["list"])

        diagnostics.clear()
        parser.actions(
            behaviorYaml(
                """
                items:
                  - mechanic: typed
                    list: { a: 1 }
                """,
            )["items"],
        )
        assertEquals(listOf("QL-CFG-021"), diagnostics.map { it.code.id })
    }

    @Test
    fun `a choice and a free value refuse a collection`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = parser(diagnostics)
        parser.actions(behaviorYaml("items:\n  - mode{mode=[a]}")["items"])
        assertEquals(listOf("QL-CFG-021"), diagnostics.map { it.code.id })
        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - free{value=[a]}")["items"])
        assertEquals(emptyList<String>(), diagnostics.map { it.code.id })
    }

    @Test
    fun `an argument may be registered twice only once`() {
        org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
            wordSchema {
                required("a", ValueType.TEXT)
                optional("a", ValueType.TEXT)
            }
        }
    }

    @Test
    fun `a plugin word that is now installed is kept`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val action =
            checkNotNull(
                parser(diagnostics) { it == "RealisticSeasons" }
                    .actions(behaviorYaml("items:\n  - seasonal{type=winter}")["items"])
                    .single(),
            )
        assertEquals("seasonal", action.mechanic.name)
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }

    @Test
    fun `a short action refuses an unknown word, a missing plugin and a broken brace`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = parser(diagnostics)
        parser.actions(behaviorYaml("items:\n  - soumd{s=x}")["items"])
        assertEquals(listOf("MA-BHV-011"), diagnostics.map { it.code.id })
        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - seasonal{type=winter}")["items"])
        assertEquals(listOf("MA-CFG-030"), diagnostics.map { it.code.id })
        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - sound{s=x")["items"])
        assertEquals(listOf("QL-CFG-021"), diagnostics.map { it.code.id })
    }

    @Test
    fun `a goal of a registry and a list argument in a short action`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = parser(diagnostics)
        val goal = checkNotNull(parser.goal(behaviorYaml("goal: graze")["goal"]!!))
        assertEquals("graze", goal.name)
        val action =
            checkNotNull(
                parser.actions(behaviorYaml("items:\n  - typed{list=[a, b]}")["items"]).single(),
            )
        assertEquals(listOf("a", "b"), action.mechanic.args["list"])
        assertEquals(emptyList<Diagnostic>(), diagnostics)
    }
}
