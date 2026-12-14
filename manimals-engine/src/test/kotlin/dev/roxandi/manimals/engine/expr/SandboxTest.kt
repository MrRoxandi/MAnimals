package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.DiagnosticCode
import org.apache.commons.jexl3.JexlContext
import org.apache.commons.jexl3.JexlEngine
import org.apache.commons.jexl3.JexlException
import org.apache.commons.jexl3.MapContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Duration

private val ATTACKS =
    listOf(
        "''.getClass()",
        "''.class.forName('java.lang.Runtime')",
        "mood.getClass()",
        "night.class",
        "java.lang.System",
        "java.lang.System.exit(1)",
        "System:exit(1)",
        "new('java.io.File','x')",
        "new java.io.File('x')",
        "x = 1",
        "x += 1",
        "trust += 1",
        "trust := 1",
        "trust++ > 0",
        "--trust > 0",
        "var x = 1",
        "let x = 1",
        "const x = 1",
        "night; night",
        "for (x : [1]) { x }",
        "for(;;) true",
        "while (true) {}",
        "do {} while (true)",
        "if (night) true",
        "function(x) { x }",
        "x -> x",
        "(x) => x",
        "return true",
        "import java.lang",
        "#pragma jexl.import java.lang",
        "## comment",
        "night // comment",
        "night /* comment */",
        "{'a': 1}",
        "[1, 2]",
        "_.call(0)",
        "mood[0] = 'a'",
        "mood =~ 'a*'",
        "mood =~ '(a+)+b'",
        "mood !~ mood",
        "mood =~ var(pattern)",
        "mood =~ ~/a+/",
        "size(mood) > 0",
        "empty(mood)",
        "light instanceof Integer",
        "null = mood",
        "night ?: true",
        "var(a) ?? 1",
        "var(a)?.b",
        "`\${night}`",
        "mood = 'a\\'b'",
        "light & 1 ^ 2",
        "1 << 40 > 0",
    )

@Tag("R-EXP-03")
class SandboxTest {
    @Test
    fun `an escape attempt does not compile`() {
        ATTACKS.forEach { source ->
            val compiling = Compiling()
            assertNull(compiling.condition(source), source)
            val found = compiling.diagnostics.single()
            // `size(…)` and `empty(…)` are simply not words of ours.
            val unknown = found.code == DiagnosticCode.UNKNOWN_NAME && ("size(" in source || "empty(" in source)
            val refused = found.code in setOf(DiagnosticCode.FORBIDDEN_EXPRESSION, DiagnosticCode.WRONG_VALUE)
            assertTrue(refused || unknown, "$source: $found")
        }
    }

    @Test
    fun `the examples of the rule are MA-EXP-010`() {
        listOf(
            "''.getClass()",
            "new('java.io.File','x')",
            "x = 1",
            "for(;;)",
            "x -> x",
            "java.lang.System",
        ).forEach {
            val compiling = Compiling()
            compiling.condition(it)
            assertEquals(DiagnosticCode.FORBIDDEN_EXPRESSION, compiling.diagnostics.single().code, it)
        }
    }

    // The second line of defence: JEXL itself, given the text our parser would never produce.
    @Test
    fun `the JEXL engine refuses on its own`() {
        val engine =
            Class
                .forName(
                    "dev.roxandi.quill.expr.ExpressionCompilerKt",
                ).getMethod("newSandbox")
                .invoke(null) as JexlEngine
        val view =
            Class
                .forName("dev.roxandi.quill.expr.ExprView")
                .constructors
                .single()
                .newInstance(emptyList<Any>(), AnimalView(FakeContext(), emptyMap()))
        val context: JexlContext = MapContext(mutableMapOf<String, Any>("_" to view, "s" to "text"))
        val attacks =
            listOf(
                "''.getClass()",
                "''.class",
                "s.getClass()",
                "s.class.classLoader",
                "s.length()",
                "_.getClass()",
                "_.class",
                "_.class.classLoader",
                "_.hashCode()",
                "_.toString()",
                "_.wait()",
                "_.context",
                "_.calls",
                "_.getContext().value('x', null)",
                "new('java.io.File','x')",
                "new('java.lang.String','x')",
                "x = 1",
                "s = 1",
                "s += 1",
                "for (i : [1]) i",
                "while (true) true",
                "var x = 1; x",
                "x -> x",
                "function() { 1 }",
                "#pragma jexl.import java.lang\n1",
                "System:exit(1)",
            )
        attacks.forEach { attack ->
            assertThrows(JexlException::class.java, { engine.createExpression(attack).evaluate(context) }, attack)
        }
    }

    @Test
    fun `huge and deeply nested input is refused at once`() {
        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            val huge =
                listOf(
                    "night" + " & night".repeat(100_000),
                    "mood = '" + "a".repeat(100_000) + "'",
                    "light > " + "9".repeat(100_000),
                    "(".repeat(2000) + "night" + ")".repeat(2000),
                    "(".repeat(33) + "night" + ")".repeat(33),
                    "!".repeat(33) + "night",
                    "light > " + "-".repeat(33) + "1",
                    "abs(".repeat(500),
                    "min(".repeat(40) + "1" + ", 1)".repeat(40) + " > 0",
                    "night ? ".repeat(40) + "night" + " : night".repeat(40),
                    "night" + " & night".repeat(300),
                    "light > 1" + " + 1".repeat(600),
                )
            huge.forEach {
                val compiling = Compiling()
                assertNull(compiling.condition(it), it.take(40))
                assertEquals(1, compiling.diagnostics.size)
            }
        }
    }

    @Test
    fun `no input overflows the stack of a small thread`() {
        val sources =
            listOf(
                "a" + ":a".repeat(1999),
                "mood = a" + ":a".repeat(1990),
                "#" + "a".repeat(3999),
                "'" + "a".repeat(3998) + "'",
                "1".repeat(4000),
                " ".repeat(4000),
                "night" + " | night".repeat(255),
                "(".repeat(32) + "night" + ")".repeat(32),
                "light > 1" + " + 1".repeat(510),
                "!(".repeat(16) + "night" + ")".repeat(16),
            )
        var failure: Throwable? = null
        val thread =
            Thread(null, {
                sources.forEach {
                    Compiling().condition(it)?.test(
                        FakeContext(
                            mapOf(
                                "night" to false,
                                "light" to 1,
                            ),
                        ),
                    )
                }
            }, "small", 256 * 1024L)
        thread.setUncaughtExceptionHandler { _, e -> failure = e }
        thread.start()
        thread.join()
        assertNull(failure)
    }

    @Test
    fun `the largest accepted input compiles and evaluates quickly`() {
        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            val compiling = Compiling()
            val sources =
                listOf(
                    "(".repeat(32) + "night" + ")".repeat(32),
                    "night" + " | night".repeat(255),
                    "mood in [" + List(300) { "block_$it" }.joinToString() + "]",
                    // Nesting that a backtracking parser would take exponential time on.
                    "min(".repeat(31) + "1" + ", 1)".repeat(31) + " > 0",
                    "- ".repeat(32) + "1 > 0",
                    "!(".repeat(16) + "night" + ")".repeat(16),
                    "(night ? ".repeat(16) + "night" + " : night)".repeat(16),
                    "((night & ".repeat(16) + "night" + ") | night)".repeat(16),
                )
            sources.forEach { compiling.condition(it)!!.test(FakeContext(mapOf("night" to false, "mood" to "x"))) }
            val big = compiling.formula("1000000000000 * ".repeat(25) + "1000000000000")!!
            assertEquals(-1.0, big.evaluate(FakeContext(), -1.0))
            assertEquals(emptyList<Any>(), compiling.diagnostics)
        }
    }

    @Test
    fun `a value of the host that is not a number, a flag or a text never reaches JEXL`() {
        val compiling = Compiling()
        val expression = compiling.condition("var(x) = 'a'")!!
        listOf<Any>(listOf("a"), Any(), Runtime.getRuntime(), "a".repeat(2000)).forEach {
            compiling.clock.advanceTicks(1200)
            assertEquals(false, expression.test(FakeContext(mapOf("var(x)" to it))))
        }
        assertEquals(4, compiling.warnings.size)
    }

    @Test
    fun `texts are never joined`() {
        val compiling = Compiling()
        val joined = compiling.condition("var(a) + var(a) = 'abab'")
        assertNull(joined)
        val formula = compiling.formula("var(a) + var(a)")!!
        assertEquals(-1.0, formula.evaluate(FakeContext(mapOf("var(a)" to "ab")), -1.0))
        assertEquals(4.0, formula.evaluate(FakeContext(mapOf("var(a)" to "2")), -1.0))
    }
}
