package dev.roxandi.manimals.benchmarks

import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.expr.CompiledExpr
import dev.roxandi.manimals.engine.expr.ConditionContext
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.manimals.engine.expr.FunctionRegistry
import dev.roxandi.manimals.engine.expr.test
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.manimals.testkit.VirtualClock
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.BenchmarkMode
import org.openjdk.jmh.annotations.Level
import org.openjdk.jmh.annotations.Mode
import org.openjdk.jmh.annotations.OutputTimeUnit
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State
import java.util.concurrent.TimeUnit

private const val SOURCE = "need(hunger) > 0.7 & !night"

/** The evaluation of a simple condition (P0-07), for the baseline. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
open class ExpressionBenchmark {
    private lateinit var condition: CompiledExpr<Boolean>
    private lateinit var context: ConditionContext

    @Setup(Level.Iteration)
    fun setup() {
        val compiler = ExpressionCompiler(FunctionRegistry { false }, VirtualClock()) { error(it) }
        condition = checkNotNull(compiler.condition(SOURCE, SourcePos("benchmark", 1, 1), mutableListOf()))
        context =
            object : ConditionContext {
                override val random = SeededRandom(1)

                override fun value(
                    name: String,
                    args: List<Any>,
                ): Any = if (name == "night") false else 0.8
            }
    }

    @Benchmark
    fun evaluate(): Boolean = condition.test(context)
}
