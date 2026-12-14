package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.testkit.VirtualClock
import dev.roxandi.quill.core.Code
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("R-EXP-04")
class CompileErrorTest {
    private fun fails(
        source: String,
        code: Code,
        formula: Boolean = false,
    ): String {
        val compiling = Compiling()
        assertNull(if (formula) compiling.formula(source) else compiling.condition(source), source)
        val found = compiling.diagnostics.firstOrNull { it.code == code }
        assertNotNull(found, "$source: ${compiling.diagnostics}")
        assertEquals(AT, checkNotNull(found).pos)
        return found.message + " " + found.hint
    }

    @Test
    fun `an unknown function or variable is MA-EXP-001 with a hint`() {
        assertTrue("bravery" in fails("bravry < 0.4", DiagnosticCode.UNKNOWN_NAME))
        assertTrue("need" in fails("nead(hunger) > 1", DiagnosticCode.UNKNOWN_NAME))
        fails("rain = weather", DiagnosticCode.UNKNOWN_NAME)
        fails("near(#a, 1) & xyzzy", DiagnosticCode.UNKNOWN_NAME)
    }

    @Test
    fun `an unknown or a missing argument is MA-EXP-002 with a hint`() {
        val message = fails("need(hungr) > 0.5", DiagnosticCode.UNKNOWN_ARGUMENT)
        assertTrue("hungr" in message && "hunger" in message, message)
        fails("emotion(joy) > 0", DiagnosticCode.UNKNOWN_ARGUMENT)
        fails("need > 0", DiagnosticCode.UNKNOWN_NAME)
        failsAny("need() > 0")
        failsAny("need(hunger, thirst) > 0")
        failsAny("night(1)")
        failsAny("need(1) > 0")
        failsAny("need(#hunger) > 0")
        failsAny("near(1, 1)")
        failsAny("holding(1)")
        failsAny("papi(name) > 1")
        failsAny("owner_near(night)")
    }

    @Test
    fun `types are checked`() {
        val wrong =
            listOf(
                "need(hunger)",
                "night > 1",
                "night + 1 > 1",
                "mood > calm",
                "mood = 1",
                "light = 'bright'",
                "!light",
                "-night",
                "night & light",
                "mood + 'a' = 'b'",
                "#predator = 'x'",
                "#a > 1",
                "mood in 1..2",
                "light in [bright]",
                "light in [1, bright]",
                "night in [true]",
                "mood < 1 < 2",
                "1 < light < 3",
                "light ? 1 : 2",
                "night ? 1 : mood",
                "light in night..3",
            )
        wrong.forEach { failsAny(it) }
        failsAny("night", formula = true)
        failsAny("mood", formula = true)
    }

    private fun failsAny(
        source: String,
        formula: Boolean = false,
    ) {
        val compiling = Compiling()
        assertNull(if (formula) compiling.formula(source) else compiling.condition(source), source)
        val found = compiling.diagnostics.single()
        assertTrue(found.code.id.startsWith("QL-EXP-") || found.code.id == "QL-CFG-021", "$source: $found")
    }

    @Test
    fun `a malformed expression is an error`() {
        val malformed =
            listOf(
                "",
                "   ",
                "night &",
                "& night",
                "(night",
                "night)",
                "night night",
                "need(hunger > 1",
                "block_below in [grass_block",
                "block_below in grass_block",
                "light in 1",
                "mood = 'calm",
                "light > 1x",
                "light > .5",
                "light > 1e999",
                "state_time > 1.01s",
                "night ? 1",
                "\${graze_on}",
                "near(#, 1)",
                "light > @",
                "# > 1",
            )
        malformed.forEach { failsAny(it) }
    }

    @Test
    fun `quoted names are not plugin dependencies`() {
        val compiling = Compiling()
        assertTrue(compiling.condition("var('season') = 'temperature'") != null, compiling.diagnostics.toString())
        assertTrue(compiling.diagnostics.isEmpty())
    }

    @Test
    @Tag("R-CFG-11")
    fun `a word of an absent plugin switches the rule off with a warning`() {
        val message = fails("season = winter", DiagnosticCode.MISSING_PLUGIN)
        assertTrue("RealisticSeasons" in message, message)
        fails("temperature > 5", DiagnosticCode.MISSING_PLUGIN)
        // Real mistakes in the same expression come first.
        fails("season = winter & oops", DiagnosticCode.UNKNOWN_NAME)
    }

    @Test
    @Tag("R-BRG-02")
    fun `the season and the temperature compile with RealisticSeasons`() {
        val compiler = ExpressionCompiler(FunctionRegistry { it == REALISTIC_SEASONS }, VirtualClock()) {}
        val diagnostics = mutableListOf<Diagnostic>()
        assertTrue(compiler.condition("season = winter & temperature < 0", AT, diagnostics) != null)
        assertEquals(emptyList<Any>(), diagnostics)
    }

    @Test
    @Tag("R-CFG-11")
    fun `papi is MA-CFG-030 without PlaceholderAPI and compiles with it`() {
        val diagnostics = mutableListOf<Diagnostic>()
        ExpressionCompiler(FunctionRegistry { false }, VirtualClock()) {}
            .condition("papi('%x%') = 'y'", AT, diagnostics)
        assertEquals(DiagnosticCode.MISSING_PLUGIN, diagnostics.single().code)
        assertTrue("PlaceholderAPI" in diagnostics.single().message, diagnostics.single().message)

        assertTrue(Compiling().condition("papi('%x%') = 'y'") != null)
    }

    @Test
    fun `a word cannot be registered twice or shadow a keyword`() {
        val registry = testRegistry()
        assertThrows(IllegalArgumentException::class.java) {
            registry.register(FunctionSignature("night", emptyList(), ExprType.BOOL))
        }
        assertThrows(IllegalArgumentException::class.java) {
            registry.register(FunctionSignature("for", emptyList(), ExprType.BOOL))
        }
    }
}
