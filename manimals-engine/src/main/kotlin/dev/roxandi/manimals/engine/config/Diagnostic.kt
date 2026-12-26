package dev.roxandi.manimals.engine.config

import dev.roxandi.quill.core.Code
import dev.roxandi.quill.core.Severity

typealias Diagnostic = dev.roxandi.quill.core.Diagnostic
typealias DiagnosticSink = dev.roxandi.quill.core.DiagnosticSink
typealias Severity = dev.roxandi.quill.core.Severity

/** The game's own diagnostic codes; the codes of Quill (`QL-…`) are reported as they are. */
enum class DiagnosticCode(
    override val id: String,
    override val severity: Severity,
) : Code {
    ID_MISMATCH("MA-CFG-002", Severity.ERROR),
    IGNORED_FILE("MA-CFG-003", Severity.WARNING),
    UNUSED_PARAM("MA-CFG-012", Severity.WARNING),
    MISSING_KEY("MA-CFG-022", Severity.ERROR),
    IGNORED_MEAN("MA-CFG-023", Severity.WARNING),
    MISSING_PLUGIN("MA-CFG-030", Severity.WARNING),
    NO_SEASONS("MA-CFG-031", Severity.WARNING),
    UNKNOWN_TARGET("MA-BHV-010", Severity.ERROR),
    UNKNOWN_ACTION("MA-BHV-011", Severity.ERROR),
    MISSING_ANIMATION("MA-BHV-012", Severity.WARNING),
    RESERVED_WORD("MA-BHV-013", Severity.WARNING),
    INSTANT_CYCLE("MA-BHV-020", Severity.ERROR),
    UNREACHABLE_STATE("MA-BHV-030", Severity.WARNING),
    DEAD_END("MA-BHV-031", Severity.WARNING),
    ABSTRACT_STATE("MA-BHV-040", Severity.ERROR),
    NO_RENDER("MA-COS-001", Severity.ERROR),
    MISSING_BONE("MA-COS-010", Severity.ERROR),
    INVALID_BONE("MA-COS-011", Severity.WARNING),
    SKIN_BONES("MA-COS-020", Severity.ERROR),
    ;

    companion object {
        // The codes of Quill, under the names the engine used before it took them over: one code, not a copy.
        val YAML_SYNTAX: Code = dev.roxandi.quill.core.DiagnosticCode.YAML_SYNTAX
        val EXTENDS_CYCLE: Code = dev.roxandi.quill.core.DiagnosticCode.EXTENDS_CYCLE
        val UNKNOWN_PARAM: Code = dev.roxandi.quill.core.DiagnosticCode.UNKNOWN_PARAM
        val UNKNOWN_KEY: Code = dev.roxandi.quill.core.DiagnosticCode.UNKNOWN_KEY
        val WRONG_VALUE: Code = dev.roxandi.quill.core.DiagnosticCode.VALUE_TYPE
        val SKIPPED_PATCH: Code = dev.roxandi.quill.core.DiagnosticCode.PATCH_UNMATCHED
        val UNKNOWN_NAME: Code = dev.roxandi.quill.core.DiagnosticCode.EXPR_UNKNOWN_NAME
        val UNKNOWN_ARGUMENT: Code = dev.roxandi.quill.core.DiagnosticCode.EXPR_ARGUMENT_NOT_ALLOWED
        val FORBIDDEN_EXPRESSION: Code = dev.roxandi.quill.core.DiagnosticCode.EXPR_FORBIDDEN
    }
}
