package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.quill.core.DiagnosticSink

typealias Curve = dev.roxandi.quill.core.value.Curve

fun readCurves(
    root: MapNode,
    diagnostics: MutableList<Diagnostic>,
): Map<String, Curve> {
    val sink = DiagnosticSink()
    val curves = Curve.parseNamed(root, sink)
    diagnostics += sink.diagnostics.map { Diagnostic(DiagnosticCode.WRONG_VALUE, it.message, it.pos, it.hint) }
    return curves
}
