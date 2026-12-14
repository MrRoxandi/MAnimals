package dev.roxandi.manimals.engine.config

import dev.roxandi.manimals.engine.random.nextGaussian
import dev.roxandi.manimals.engine.random.wildRoll
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.ListNode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.math.abs

private val AT = SourcePos("values.yml", 2, 3)

private fun text(value: String) = ScalarNode(value, ScalarType.STRING, AT)

private fun wrong(node: RawNode): String {
    val sink = DiagnosticSink()
    assertNull(TicksValueType.parse(node, sink))
    return sink.diagnostics
        .single()
        .code.id
}

@Tag("R-CFG-09")
class GameValuesTest {
    @Test
    fun `the tick type reads the units of the game and writes the shortest one`() {
        assertEquals(72_000L, TicksValueType.parse(text("3gd"), DiagnosticSink())?.ticks ?: -1L)
        assertEquals(1_728_000L, TicksValueType.parse(text("1d"), DiagnosticSink())?.ticks ?: -1L)
        assertEquals(30L, TicksValueType.parse(text("1.5s"), DiagnosticSink())?.ticks ?: -1L)
        assertEquals("0t", TicksValueType.format(Ticks(0)))
        assertEquals("1d", TicksValueType.format(Ticks(1_728_000)))
        assertEquals("75m", TicksValueType.format(Ticks(90_000)))
        assertEquals("QL-CFG-021", wrong(ListNode(emptyList(), AT)))
        assertEquals("QL-CFG-021", wrong(ScalarNode("~", ScalarType.NULL, AT)))
        assertEquals("QL-CFG-021", wrong(text("soon")))
    }

    @Test
    fun `a density reads a ratio of blocks and writes it back`() {
        val density = DensityValueType.parse(text("6/4b"), DiagnosticSink())
        assertEquals(Density(6.0, 4.0), density)
        assertEquals("6/4b", DensityValueType.format(Density(6.0, 4.0)))
        val sink = DiagnosticSink()
        assertNull(DensityValueType.parse(text("6/4x"), sink))
        assertEquals(
            "QL-CFG-021",
            sink.diagnostics
                .single()
                .code.id,
        )
    }

    @Test
    fun `a formula keeps its text without the equals sign`() {
        assertEquals(Formula("1 + 2"), FormulaValueType.parse(text("=1 + 2"), DiagnosticSink()))
        assertEquals("=1 + 2", FormulaValueType.format(Formula("1 + 2")))
        listOf("1 + 2", "=", "=   ").forEach { source ->
            val sink = DiagnosticSink()
            assertNull(FormulaValueType.parse(text(source), sink), source)
            assertEquals(
                "QL-CFG-021",
                sink.diagnostics
                    .single()
                    .code.id,
                source,
            )
        }
        val sink = DiagnosticSink()
        assertNull(FormulaValueType.parse(ListNode(emptyList(), AT), sink))
        assertEquals(
            "QL-CFG-021",
            sink.diagnostics
                .single()
                .code.id,
        )
    }

    @Test
    fun `a period needs at least one tick and says so once`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = ValueParser(diagnostics)
        assertEquals(Ticks(20), parser.period(text("1s")))
        assertNull(parser.period(text("0")))
        assertEquals(1, diagnostics.size)
        assertEquals("QL-CFG-021", diagnostics.single().code.id)
        assertTrue("at least 1t" in diagnostics.single().message)
    }

    @Test
    fun `a decimal keeps its minimum and reports a wrong one`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = ValueParser(diagnostics)
        assertEquals(0.5, parser.decimal(text("0.5"), 0.0, "a share"))
        assertNull(parser.decimal(text("-1"), 0.0, "a share"))
        assertEquals("a share", diagnostics.last().message)
        diagnostics.clear()
        assertNull(parser.decimal(text("x"), 0.0, "a share"))
        assertEquals("a share", diagnostics.single().message)
    }

    @Test
    fun `a keyword is one of the known words`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = ValueParser(diagnostics)
        val words = mapOf("soft" to 1, "hard" to 2)
        assertEquals(1, parser.keyword(text("soft"), words, "a mode"))
        assertNull(parser.keyword(text("medium"), words, "a mode"))
        assertEquals("a mode", diagnostics.last().message)
        diagnostics.clear()
        assertNull(parser.keyword(text("soft"), emptyMap(), "a mode"))
        assertEquals(1, diagnostics.size)
    }

    @Test
    fun `a positive and a non-negative count differ at zero`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = ValueParser(diagnostics)
        assertEquals(2, parser.positive(text("2")))
        assertNull(parser.positive(text("0")))
        assertEquals(0, parser.nonNegative(text("0")))
        assertNull(parser.nonNegative(text("-1")))
        assertNull(parser.positive(text("x")))
        assertTrue(diagnostics.size >= 2)
    }

    @Test
    fun `a provided id needs its provider`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = ValueParser(diagnostics)
        assertEquals(ProvidedId("minecraft", "egg"), parser.providedId(text("minecraft:egg")))
        assertNull(parser.providedId(text("egg")))
        assertEquals("QL-CFG-021", diagnostics.single().code.id)
    }

    @Test
    fun `a duration range is read from both ends`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = ValueParser(diagnostics)
        assertEquals(ValueRange(Ticks(20), Ticks(40)), parser.durationRange(text("1s..2s")))
        assertNull(parser.durationRange(text("2s..1s")))
        assertEquals(1, diagnostics.size)
        diagnostics.clear()
        assertNull(parser.durationRange(text("2s")))
        assertEquals(1, diagnostics.size)
    }

    @Test
    fun `the helpers of the value module`() {
        assertEquals(3.0, readNumber("3"))
        assertEquals(0.5, readNumber("5e-1"))
        assertNull(readNumber("NaN"))
        assertNull(readNumber("x"))
        assertEquals(Ticks(0), readTicks("0"))
        assertEquals(Ticks(1_800_000), readTicks("1d1h"))
        assertNull(readTicks("1x"))
        assertNull(readTicks("1.5t"))
        assertEquals(Ticks(30), readTicks("1.5s"))
        assertEquals("grain", closest("graim", listOf("grain", "seeds")))
        assertEquals("grain", closest("grainx", listOf("grain")))
        assertEquals("grain", closest("gain", listOf("grain")))
        assertNull(closest("", listOf("grain")))
        assertEquals("", closest("x", listOf("")))
        assertNull(readNumber(""))
        assertNull(readNumber("Infinity"))
        assertNull(readNumber("1e999"))
        assertNull(closest("far", listOf("grain")))
    }

    @Test
    fun `a scalar reader refuses a collection, a flag and a null`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val parser = ValueParser(diagnostics)
        val wrong =
            listOf(
                ListNode(emptyList(), AT),
                MapNode(emptyMap(), AT),
                ScalarNode("true", ScalarType.BOOL, AT),
                ScalarNode("~", ScalarType.NULL, AT),
            )
        wrong.forEach { node ->
            diagnostics.clear()
            assertNull(parser.decimal(node, 0.0, "a share"))
            assertEquals("QL-CFG-021", diagnostics.single().code.id)
            diagnostics.clear()
            assertNull(parser.keyword(node, mapOf("soft" to 1), "a mode"))
            assertEquals("QL-CFG-021", diagnostics.single().code.id)
        }
        diagnostics.clear()
        assertNull(parser.period(text("soon")))
        assertEquals(1, diagnostics.size)
    }

    @Test
    fun `a wild gene is rolled inside its bounds`() {
        val normal = wildRoll(0.0, 1.0, 0.5, 0.1, SeededRandom(3))
        assertTrue(normal in 0.0..1.0)
        val uniform = wildRoll(2.0, 4.0, null, 0.1, SeededRandom(3))
        assertTrue(uniform in 2.0..4.0)
        val clamped = wildRoll(0.0, 0.1, 5.0, 100.0, SeededRandom(3))
        assertEquals(0.1, clamped)
        val gaussian = SeededRandom(7).nextGaussian()
        assertTrue(abs(gaussian) < 6.0)
    }
}
