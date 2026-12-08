package dev.roxandi.manimals.benchmarks

import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.expr.ConditionContext
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.manimals.engine.expr.FunctionRegistry
import dev.roxandi.manimals.engine.expr.test
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.manimals.testkit.VirtualClock

private const val ROUNDS = 10
private const val EVALUATIONS = 1_000_000

// ponytail: a plain timing loop, enough to see the order of magnitude; JMH comes with the baseline (TODO(Q-44)).
fun main() {
    val compiler = ExpressionCompiler(FunctionRegistry { false }, VirtualClock()) { error(it) }
    val source = "need(hunger) > 0.7 & !night"
    val condition = checkNotNull(compiler.condition(source, SourcePos("benchmark", 1, 1), mutableListOf()))
    val context =
        object : ConditionContext {
            override val random = SeededRandom(1)

            override fun value(
                name: String,
                args: List<Any>,
            ): Any = if (name == "night") false else 0.8
        }
    // The first rounds warm up the JVM; the last one is the figure.
    repeat(ROUNDS) { round ->
        var passed = 0
        val start = System.nanoTime()
        repeat(EVALUATIONS) { if (condition.test(context)) passed++ }
        val nanos = (System.nanoTime() - start) / EVALUATIONS
        check(passed == EVALUATIONS)
        println("round ${round + 1}: $nanos ns per evaluation of \"$source\"")
    }
}
