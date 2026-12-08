package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.shorten
import dev.roxandi.manimals.engine.time.GameClock
import org.apache.commons.jexl3.JexlBuilder
import org.apache.commons.jexl3.JexlContext
import org.apache.commons.jexl3.JexlEngine
import org.apache.commons.jexl3.JexlException
import org.apache.commons.jexl3.JexlExpression
import org.apache.commons.jexl3.JexlFeatures
import org.apache.commons.jexl3.introspection.JexlPermissions
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicLong

// One minute of 20 ticks per second.
private const val WARNING_PERIOD = 1_200L

/**
 * Compiles conditions and formulas once, at load (R-EXP-05). A wrong one gives a diagnostic and null.
 * [curves] are the ones `curve(name, x)` may use; a compiled expression keeps them.
 * [warn] gets the failures of evaluation, at most once a minute of [clock] for each expression (R-EXP-06).
 */
class ExpressionCompiler(
    registry: FunctionRegistry,
    private val clock: GameClock,
    private val curves: Map<String, Curve> = emptyMap(),
    private val warn: (String) -> Unit,
) {
    private val translator = ShortSyntaxTranslator(registry, curves.keys)
    private val jexl = newSandbox()

    fun condition(
        source: String,
        at: SourcePos,
        diagnostics: MutableList<Diagnostic>,
    ): CompiledExpr<Boolean>? = compile(source, ExprType.BOOL, at, diagnostics) { it as? Boolean }

    /** [source] of a `=…` field is without the `=`. */
    fun formula(
        source: String,
        at: SourcePos,
        diagnostics: MutableList<Diagnostic>,
    ): CompiledExpr<Double>? =
        compile(source, ExprType.NUMBER, at, diagnostics) { (it as? Double)?.takeIf(Double::isFinite) }

    private fun <T : Any> compile(
        source: String,
        type: ExprType,
        at: SourcePos,
        diagnostics: MutableList<Diagnostic>,
        read: (Any?) -> T?,
    ): CompiledExpr<T>? {
        fun report(
            code: DiagnosticCode,
            message: String?,
            hint: String? = null,
        ): Nothing? {
            diagnostics += Diagnostic(code, "$message in \"${shorten(source)}\"", at, hint)
            return null
        }
        return try {
            val translation = translator.translate(source, type)
            val plugin = translation.missingPlugin
            if (plugin == null) {
                val script = jexl.createExpression(translation.code)
                val view = { context: ConditionContext -> AnimalView(translation.calls, curves, context) }
                CompiledExpr(translation.text, script, view, read, clock) { reason ->
                    // A line break from a config or the host must not start a line of the log.
                    val message = "$at: \"${shorten(source)}\" failed: $reason"
                    warn(message.map { if (it.isISOControl()) ' ' else it }.joinToString(""))
                }
            } else {
                report(DiagnosticCode.MISSING_PLUGIN, "needs the plugin $plugin")
            }
        } catch (e: ExprException) {
            report(e.code, e.message, e.hint)
        } catch (e: JexlException) {
            // The translator should leave nothing that JEXL refuses.
            report(DiagnosticCode.FORBIDDEN_EXPRESSION, e.message)
        }
    }
}

/** A compiled condition or formula. Safe to share between threads: each evaluation gets its own context. */
class CompiledExpr<T : Any> internal constructor(
    /** The JEXL of R-EXP-01. */
    val jexl: String,
    private val script: JexlExpression,
    private val view: (ConditionContext) -> AnimalView,
    private val read: (Any?) -> T?,
    private val clock: GameClock,
    private val failed: (String) -> Unit,
) {
    private val nextWarning = AtomicLong(Long.MIN_VALUE)

    /** The value, or [fallback] if the evaluation fails (R-EXP-06): nothing here may stop the tick. */
    @Suppress("TooGenericExceptionCaught")
    fun evaluate(
        context: ConditionContext,
        fallback: T,
    ): T =
        try {
            read(script.evaluate(SingleValue(view(context)))) ?: fail("no usable result", fallback)
        } catch (e: Exception) {
            val cause = generateSequence<Throwable>(e) { it.cause }.last()
            fail(cause.message ?: cause.javaClass.simpleName, fallback)
        }

    private fun fail(
        reason: String,
        fallback: T,
    ): T {
        val now = clock.tick
        val next = nextWarning.get()
        if (now >= next && nextWarning.compareAndSet(next, now + WARNING_PERIOD)) failed(reason)
        return fallback
    }
}

/** A condition that fails is false. */
fun CompiledExpr<Boolean>.test(context: ConditionContext): Boolean = evaluate(context, false)

private class SingleValue(
    private val view: AnimalView,
) : JexlContext {
    override fun get(name: String): Any? = view.takeIf { has(name) }

    override fun has(name: String): Boolean = name == "_"

    override fun set(
        name: String,
        value: Any?,
    ): Unit = throw UnsupportedOperationException("expressions only read")
}

/** The second line of the sandbox (R-EXP-03): no statements of any kind, and no class but [AnimalView]. */
internal fun newSandbox(): JexlEngine =
    JexlBuilder()
        .features(JexlFeatures.createNone().methodCall(true).structuredLiteral(true))
        .permissions(OnlyAnimalView)
        .strict(true)
        .silent(false)
        .safe(false)
        .antish(false)
        .cache(0)
        .create()

// Not JexlPermissions.ClassPermissions: that also allows what an allowed class inherits, `getClass()` among it.
private object OnlyAnimalView : JexlPermissions {
    private val view = AnimalView::class.java

    override fun allow(pack: Package): Boolean = pack == view.`package`

    override fun allow(clazz: Class<*>): Boolean = clazz == view

    override fun allow(ctor: Constructor<*>): Boolean = false

    override fun allow(field: Field): Boolean = false

    override fun allow(method: Method): Boolean = method.declaringClass == view

    override fun allow(
        clazz: Class<*>,
        method: Method,
    ): Boolean = allow(clazz) && allow(method)

    override fun compose(vararg src: String): JexlPermissions = this
}
