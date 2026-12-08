package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Density
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.Distribution
import dev.roxandi.manimals.engine.config.Rate
import dev.roxandi.manimals.engine.config.ScalarNode
import dev.roxandi.manimals.engine.config.ScalarType
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.Ticks
import dev.roxandi.manimals.engine.config.ValueParser
import dev.roxandi.manimals.engine.config.ValueRange
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.manimals.engine.expr.testRegistry
import dev.roxandi.manimals.testkit.VirtualClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextAndActionsTest {
    private val at = SourcePos("f.yml", 1, 1)

    private fun Line.args(text: String = this.text): List<Arg>? = arguments(0, text.length) { _, _ -> }

    @Test
    fun `arguments are split outside brackets and quotes`() {
        val line = Line("a=1, b=[x, y], c='p, q'", at)
        val args = checkNotNull(line.args())
        assertEquals(listOf("a", "b", "c"), args.map { it.name })
        assertEquals("1", (args[0].value as ScalarNode).value)
        assertEquals("[x, y]", (args[1].value as ScalarNode).value)
        assertEquals("p, q", (args[2].value as ScalarNode).value)

        val quoted = checkNotNull(Line("""a="x y", b=[[1, 2], 3], c=' x '""", at).args())
        assertEquals("x y", (quoted[0].value as ScalarNode).value)
        assertEquals("[[1, 2], 3]", (quoted[1].value as ScalarNode).value)
        assertEquals(" x ", (quoted[2].value as ScalarNode).value)

        val nested = checkNotNull(Line("a={b: 1}, c=(d)", at).args())
        assertEquals("{b: 1}", (nested[0].value as ScalarNode).value)
        assertEquals("(d)", (nested[1].value as ScalarNode).value)
    }

    @Test
    fun `empty arguments and quoted braces`() {
        assertTrue(Line("  ", at).args().orEmpty().isEmpty())
        assertTrue(Line("{}", at).arguments(1, 1) { _, _ -> }.orEmpty().isEmpty())
        val line = Line("a='{b}'", at)
        assertEquals("{b}", (checkNotNull(line.args()).single().value as ScalarNode).value)
    }

    @Test
    fun `broken arguments point at the broken part`() {
        val wrong = mutableListOf<Pair<SourcePos, String>>()
        assertNull(Line("a=[1", at).arguments(0, 4) { pos, message -> wrong += pos to message })
        assertNull(Line("a=]", at).arguments(0, 3) { pos, message -> wrong += pos to message })
        assertNull(Line("a='x", at).arguments(0, 4) { pos, message -> wrong += pos to message })
        assertNull(Line("a", at).arguments(0, 1) { pos, message -> wrong += pos to message })
        assertNull(Line("a b=1", at).arguments(0, 5) { pos, message -> wrong += pos to message })
        assertNull(Line("a!=2", at).arguments(0, 4) { pos, message -> wrong += pos to message })
        assertNull(Line("a= ", at).arguments(0, 3) { pos, message -> wrong += pos to message })
        assertNull(Line("a=1,", at).args())
        assertEquals(7, wrong.size, wrong.toString())
        assertTrue(wrong.all { it.first.file == "f.yml" })
    }

    @Test
    fun `closing braces are found through nesting and quotes`() {
        assertEquals(7, Line("a{b{c}}", at).closing(1))
        assertEquals(6, Line("a{'}'}", at).closing(1))
        assertNull(Line("a{b", at).closing(1))
        assertNull(Line("a{", at).closing(1))
        assertNull(Line("abc", at).closing(0))
    }

    @Test
    fun `the type of a piece follows its text`() {
        assertEquals(ScalarType.BOOL, typeOf("true"))
        assertEquals(ScalarType.INT, typeOf("12"))
        assertEquals(ScalarType.FLOAT, typeOf("1.5"))
        assertEquals(ScalarType.STRING, typeOf("text"))
        assertEquals(ScalarType.STRING, typeOf(""))
    }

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
        assertEquals(listOf("MA-CFG-021"), diagnostics.map { it.code.id })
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
                          - typed{rate=2/s, density=6/4b, range=0.1..0.2, time=1s..2s, dist=normal(1,0.1), chance=5%, item=minecraft:saddle, tag=predator, formula='=1+2', flag=true, count=3, num=2.5, list=[a, b]}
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
                "rate=x" to "MA-CFG-021",
                "density=x" to "MA-CFG-021",
                "range=x" to "MA-CFG-021",
                "time=x" to "MA-CFG-021",
                "dist=x" to "MA-CFG-021",
                "chance=2" to "MA-CFG-021",
                "item=egg" to "MA-CFG-021",
                "tag=#predator" to "MA-CFG-021",
                "formula=1+2" to "MA-CFG-021",
                "flag=maybe" to "MA-CFG-021",
                "count=1.5" to "MA-CFG-021",
                "num=x" to "MA-CFG-021",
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
        assertEquals(listOf("MA-CFG-021"), diagnostics.map { it.code.id })
        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - free{value=x}")["items"])
        assertEquals(emptyList<String>(), diagnostics.map { it.code.id })
        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - nested{cfg=x}")["items"])
        assertEquals(emptyList<String>(), diagnostics.map { it.code.id })
        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - free{other=x}")["items"])
        assertEquals(listOf("MA-CFG-020"), diagnostics.map { it.code.id })

        diagnostics.clear()
        parser.actions(behaviorYaml("items:\n  - mechanic: mode\n    mode: [a]")["items"])
        assertEquals(listOf("MA-CFG-021"), diagnostics.map { it.code.id })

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
                "items:\n  - { mechanic: [a], s: x }" to "MA-CFG-021",
                "items:\n  - { mechanic: soumd, s: x }" to "MA-BHV-011",
                "items:\n  - { mechanic: sound, s: x, target: [a] }" to "MA-CFG-021",
                "items:\n  - { mechanic: sound, s: x, target: 'self extra' }" to "MA-CFG-021",
                "items:\n  - { mechanic: sound, s: x, if: [a] }" to "MA-CFG-021",
                "items:\n  - { mechanic: sound, s: x, delay: soon }" to "MA-CFG-021",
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
        assertEquals(listOf("MA-CFG-021"), diagnostics.map { it.code.id })
        diagnostics.clear()
        assertNull(parser.event(behaviorYaml("on: damaged extra")["on"]!!))
        assertEquals(listOf("MA-CFG-021"), diagnostics.map { it.code.id })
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
        assertEquals(3, diagnostics.map { it.code.id }.count { it == "MA-CFG-021" })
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
        assertEquals(listOf("MA-CFG-021"), diagnostics.map { it.code.id })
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
}
