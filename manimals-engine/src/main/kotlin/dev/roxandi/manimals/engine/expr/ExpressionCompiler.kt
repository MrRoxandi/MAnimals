package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.shorten
import dev.roxandi.manimals.engine.time.GameClock
import dev.roxandi.quill.core.Clock
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.expr.ExprContext
import dev.roxandi.quill.expr.ExprScope
import java.time.ZoneOffset
import dev.roxandi.quill.expr.CompiledExpr as QuillExpr
import dev.roxandi.quill.expr.ExpressionCompiler as QuillCompiler

class ExpressionCompiler(
    registry: FunctionRegistry,
    clock: GameClock,
    private val curves: Map<String, Curve> = emptyMap(),
    warn: (String) -> Unit,
) {
    private val translator = ShortSyntaxTranslator(registry, curves.keys)
    private val compiler = QuillCompiler(registry.scope(), TickClock(clock)) { warn("${it.pos}: ${it.message}") }

    fun condition(
        source: String,
        at: SourcePos,
        diagnostics: MutableList<Diagnostic>,
    ): CompiledExpr<Boolean>? = compile(source, ExprType.BOOL, at, diagnostics, compiler::condition)

    fun formula(
        source: String,
        at: SourcePos,
        diagnostics: MutableList<Diagnostic>,
    ): CompiledExpr<Double>? = compile(source, ExprType.NUMBER, at, diagnostics, compiler::formula)

    private fun <T : Any> compile(
        source: String,
        type: ExprType,
        at: SourcePos,
        diagnostics: MutableList<Diagnostic>,
        build: (String, SourcePos, DiagnosticSink) -> QuillExpr<T>?,
    ): CompiledExpr<T>? {
        val translation =
            try {
                translator.translate(source, type)
            } catch (e: ExprException) {
                diagnostics += Diagnostic(e.code, "${e.message} in \"${shorten(source)}\"", at, e.hint)
                return null
            }
        val sink = DiagnosticSink()
        val script = build(translation.code, at, sink)
        diagnostics +=
            sink.diagnostics.map { Diagnostic(DiagnosticCode.FORBIDDEN_EXPRESSION, it.message, it.pos, it.hint) }
        return script?.let { CompiledExpr(translation.text, it, curves) }
    }
}

private class TickClock(
    private val clock: GameClock,
) : Clock {
    override val ticks get() = clock.tick
    override val nowMillis get() = ticks * dev.roxandi.quill.core.MILLIS_PER_TICK
    override val zone = ZoneOffset.UTC
}

private fun FunctionRegistry.scope() =
    ExprScope().also { scope ->
        for (name in words - setOf("tag", "random")) {
            val signature = checkNotNull(find(name))
            val result =
                when (signature.result) {
                    ExprType.NUMBER -> Double::class
                    ExprType.BOOL -> Boolean::class
                    ExprType.TEXT -> String::class
                    else -> Any::class
                }
            val args = signature.args.map { if (it == ArgType.Number) Double::class else String::class }
            if (args.isEmpty()) scope.variable(name, result) else scope.function(name, args, result)
        }
    }

class CompiledExpr<T : Any> internal constructor(
    val jexl: String,
    private val script: QuillExpr<T>,
    private val curves: Map<String, Curve>,
) {
    fun evaluate(
        context: ConditionContext,
        fallback: T,
    ): T = script.evaluate(AnimalView(context, curves), fallback)
}

fun CompiledExpr<Boolean>.test(context: ConditionContext): Boolean = evaluate(context, false)

internal class AnimalView(
    private val context: ConditionContext,
    private val curves: Map<String, Curve>,
) : ExprContext {
    override val random get() = context.random

    override fun value(
        name: String,
        args: List<Any>,
    ): Any? {
        fun number(i: Int) = args[i] as Double
        return when (name) {
            "clamp" -> {
                number(0).coerceIn(number(1), number(2))
            }

            "lerp" -> {
                number(0) + (number(1) - number(0)) * number(2)
            }

            "min" -> {
                minOf(number(0), number(1))
            }

            "max" -> {
                maxOf(number(0), number(1))
            }

            "curve" -> {
                curves.getValue(args[0] as String).at(number(1))
            }

            else -> {
                when (val value = context.value(name, args)) {
                    is Number -> value.toDouble().takeIf(Double::isFinite)
                    is Boolean -> value
                    is String -> value.takeIf { it.length <= MAX_TEXT }
                    else -> null
                }
            }
        }
    }
}

private const val MAX_TEXT = 1_024
