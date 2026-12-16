package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.manimals.testkit.Fixtures
import dev.roxandi.manimals.testkit.VirtualClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

private fun read(
    yaml: String,
    diagnostics: MutableList<Diagnostic> = mutableListOf(),
) = readCurves(YamlLoader.load("curves.yml", yaml).root as MapNode, diagnostics)

class CurveTest {
    @Test
    fun `pack curve lookup follows the expression file and falls back to global`() {
        val global = read("bite: [[0, 0], [1, 1]]\nother: [[0, 0], [1, 2]]")
        val curves = global + ("sky:bite" to global.getValue("other"))
        val compiler = ExpressionCompiler(testRegistry(), VirtualClock(), curves) {}
        val diagnostics = mutableListOf<Diagnostic>()
        val at =
            dev.roxandi.quill.core
                .SourcePos("packs/sky/behaviors/hunt.yml", 1, 1)
        val formula = compiler.formula("curve(bite, 1) + curve(other, 1)", at, diagnostics)
        assertEquals(4.0, formula?.evaluateGame(FakeContext(), 0.0))
        val other =
            dev.roxandi.quill.core
                .SourcePos("packs/farm/species/cow.yml", 1, 1)
        assertEquals(1.0, compiler.formula("curve(bite, 1)", other, diagnostics)?.evaluateGame(FakeContext(), 0.0))
        assertEquals(1.0, compiler.formula("curve(bite, 1)", AT, diagnostics)?.evaluateGame(FakeContext(), 0.0))
        assertNull(compiler.formula("java.lang.Runtime.getRuntime()", at, diagnostics))
    }

    @Test
    fun `a curve is linear between its points and flat outside them`() {
        val curve = read(Fixtures.all().getValue("curves.yml")).getValue("lay_by_hunger")
        val table =
            listOf(
                Double.NEGATIVE_INFINITY to 1.0,
                -1.0 to 1.0,
                0.0 to 1.0,
                0.25 to 0.9,
                0.5 to 0.8,
                0.75 to 0.4,
                1.0 to 0.0,
                2.0 to 0.0,
                Double.POSITIVE_INFINITY to 0.0,
            )
        table.forEach { (x, y) -> assertEquals(y, curve.at(x), 1e-9, "at $x") }
        assertThrows<IllegalArgumentException> { curve.at(Double.NaN) }
    }

    @Test
    fun `huge values do not overflow between two points`() {
        val curve = read("a: [[0, -1e308], [1, 1e308]]").getValue("a")
        assertEquals(0.0, curve.at(0.5))
    }

    @Test
    fun `a wrong curve is reported with its position and left out`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val curves =
            read(
                """
                config-version: 1
                fine: [[0, 1], ["1", 2]]
                Bad+: [[0, 1], [1, 2]]
                scalar: 5
                short: [[0, 1]]
                flat: [[0, 1], 2]
                triple: [[0, 1], [1, 2, 3]]
                word: [[0, 1], [one, 2]]
                list: [[0, 1], [1, [2]]]
                no_y: [[0, 1], [1, ~]]
                unsorted: [[1, 1], [0, 2]]
                twice: [[0, 1], [0, 2]]
                """.trimIndent(),
                diagnostics,
            )

        assertEquals(setOf("fine"), curves.keys)
        assertEquals(
            listOf("3:1", "4:9", "5:8", "6:16", "7:18", "8:16", "9:16", "10:16", "11:20", "12:17"),
            diagnostics.map { "${it.pos.line}:${it.pos.column}" },
        )
        assertEquals(setOf(DiagnosticCode.WRONG_VALUE), diagnostics.map { it.code }.toSet())
    }

    @Test
    fun `an unknown curve is a diagnostic at the expression`() {
        val compiling = Compiling()
        assertNull(compiling.formula("curve(bit, 1)"))

        val found = compiling.diagnostics.single()
        assertEquals(DiagnosticCode.UNKNOWN_ARGUMENT, found.code)
        assertEquals(AT, found.pos)
        assertEquals("did you mean \"bite\"?", found.hint)
    }

    @Test
    fun `without curves every name is unknown`() {
        val diagnostics = mutableListOf<Diagnostic>()
        val compiler = ExpressionCompiler(testRegistry(), VirtualClock()) {}
        assertNull(compiler.formula("curve('bite', 1)", AT, diagnostics))
        assertEquals(DiagnosticCode.UNKNOWN_NAME, diagnostics.single().code)
    }
}
