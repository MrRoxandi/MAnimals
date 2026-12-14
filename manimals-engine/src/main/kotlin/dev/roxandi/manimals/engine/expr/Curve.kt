package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.MapNode

typealias Curve = dev.roxandi.quill.core.value.Curve

/** A condition or a formula compiled by Quill, shared by the game vocabulary. */
typealias CompiledExpr<T> = dev.roxandi.quill.expr.CompiledExpr<T>

/** Reads `curves.yml` with the type of Quill and keeps its diagnostics as they are. */
fun readCurves(
    root: MapNode,
    diagnostics: MutableList<Diagnostic>,
): Map<String, Curve> {
    val sink = DiagnosticSink()
    val curves = Curve.parseNamed(root, sink)
    diagnostics += sink.diagnostics
    return curves
}
