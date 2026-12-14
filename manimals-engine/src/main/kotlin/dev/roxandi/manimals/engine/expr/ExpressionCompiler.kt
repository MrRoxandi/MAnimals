package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.shorten
import dev.roxandi.manimals.engine.time.GameClock
import dev.roxandi.quill.core.Clock
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.expr.CompiledExpr
import dev.roxandi.quill.expr.DurationUnit
import dev.roxandi.quill.expr.ExprContext
import dev.roxandi.quill.expr.ExprScope
import dev.roxandi.quill.expr.curves
import java.time.ZoneOffset
import dev.roxandi.quill.expr.ExpressionCompiler as QuillCompiler

/** Compiles the expressions of the game through Quill; the registry is its whole vocabulary. */
class ExpressionCompiler(
    registry: FunctionRegistry,
    clock: GameClock,
    curves: Map<String, Curve> = emptyMap(),
    private val warn: (String) -> Unit,
) {
    private val registry = registry
    private val scope =
        registry.scope().also { scope -> if (curves.isNotEmpty()) scope.curves(curves) }
    private val compiler =
        QuillCompiler(scope, TickClock(clock), DurationUnit.TICKS) { warn("${it.pos}: ${it.message}") }

    fun condition(
        source: String,
        at: SourcePos,
        diagnostics: MutableList<Diagnostic>,
    ): CompiledExpr<Boolean>? = compile(source, at, diagnostics) { sink -> compiler.condition(source, at, sink) }

    fun formula(
        source: String,
        at: SourcePos,
        diagnostics: MutableList<Diagnostic>,
    ): CompiledExpr<Double>? = compile(source, at, diagnostics) { sink -> compiler.formula(source, at, sink) }

    @Suppress("ReturnCount")
    private fun <T : Any> compile(
        source: String,
        at: SourcePos,
        diagnostics: MutableList<Diagnostic>,
        build: (DiagnosticSink) -> CompiledExpr<T>?,
    ): CompiledExpr<T>? {
        val sink = DiagnosticSink()
        val compiled = build(sink)
        diagnostics += sink.diagnostics
        if (compiled == null && sink.diagnostics.isEmpty()) {
            diagnostics +=
                Diagnostic(
                    dev.roxandi.quill.core.DiagnosticCode.EXPR_SYNTAX,
                    "the expression is not valid in " + shorten(source),
                    at,
                )
            return null
        }
        val missing = registry.missingPluginUsed(source)
        if (missing != null) {
            diagnostics +=
                Diagnostic(DiagnosticCode.MISSING_PLUGIN, "the expression needs the plugin $missing", at)
            return null
        }
        return compiled
    }
}

private fun FunctionRegistry.missingPluginUsed(source: String): String? =
    signatures.firstNotNullOfOrNull { signature ->
        val plugin = signature.plugin ?: return@firstNotNullOfOrNull null
        val pattern =
            if (signature.args.isEmpty()) {
                Regex("""\b${Regex.escape(signature.name)}\b""")
            } else {
                Regex("""\b${Regex.escape(signature.name)}\s*\(""")
            }
        if (missing(plugin) && pattern.containsMatchIn(source)) plugin else null
    }

private val FunctionRegistry.signatures: List<FunctionSignature> get() = all()

private class TickClock(
    private val clock: GameClock,
) : Clock {
    override val ticks get() = clock.tick
    override val nowMillis get() = ticks * dev.roxandi.quill.core.MILLIS_PER_TICK
    override val zone = ZoneOffset.UTC
}

/** The words that Quill registers itself; a consumer scope cannot declare them again. */
private val BUILT_IN = setOf("tag", "random")

private fun FunctionRegistry.scope(): ExprScope =
    ExprScope().also { scope ->
        for (name in words - BUILT_IN) {
            val signature = checkNotNull(find(name))
            val result = signature.result.kotlinType()
            val args = signature.args.map { it.kotlinType() }
            if (args.isEmpty()) {
                scope.variable(name, result)
            } else {
                scope.function(name, args, result)
            }
            signature.args.forEachIndexed { index, arg ->
                when (arg) {
                    is ArgType.Name -> {
                        val names = vocabularyOf(arg.kind)
                        if (!names.isNullOrEmpty()) {
                            scope.allow(name, index, *names.toTypedArray())
                        } else {
                            scope.nameArgument(name, index)
                        }
                    }

                    ArgType.Target -> {
                        scope.nameArgument(name, index, keepTag = true)
                    }

                    ArgType.Itemed -> {
                        scope.nameArgument(name, index, keepTag = true)
                    }

                    ArgType.Number, ArgType.Text -> {
                    }
                }
            }
        }
    }

private fun ExprType.kotlinType() =
    when (this) {
        ExprType.NUMBER -> Double::class
        ExprType.BOOL -> Boolean::class
        ExprType.TEXT, ExprType.TAG -> String::class
        ExprType.ANY -> Any::class
    }

private fun ArgType.kotlinType() =
    when (this) {
        ArgType.Number -> Double::class
        ArgType.Text, is ArgType.Name -> String::class
        ArgType.Target, ArgType.Itemed -> Any::class
    }

/** Gives the game words that Quill computes itself, and bounds a text a context hands back. */
internal class GameExprContext(
    private val context: ConditionContext,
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

    private companion object {
        const val MAX_TEXT = 1_024
    }
}

/** Evaluates a compiled expression with the data of one animal. */
fun <T : Any> CompiledExpr<T>.evaluateGame(
    context: ConditionContext,
    fallback: T,
): T = evaluate(GameExprContext(context), fallback)

/** A condition that fails is false. */
fun CompiledExpr<Boolean>.test(context: ConditionContext): Boolean = evaluateGame(context, false)
