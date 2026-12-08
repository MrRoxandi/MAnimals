package dev.roxandi.manimals.engine.config

enum class Severity { ERROR, WARNING }

enum class DiagnosticCode(
    val id: String,
    val severity: Severity,
) {
    YAML_SYNTAX("MA-CFG-001", Severity.ERROR),
    ID_MISMATCH("MA-CFG-002", Severity.ERROR),
    EXTENDS_CYCLE("MA-CFG-010", Severity.ERROR),
    UNKNOWN_PARAM("MA-CFG-011", Severity.ERROR),
    WRONG_VALUE("MA-CFG-021", Severity.ERROR),
    UNKNOWN_PATCH_TARGET("MA-CFG-041", Severity.WARNING),
}

/** A problem in a config, shown to the server owner. */
data class Diagnostic(
    val code: DiagnosticCode,
    val message: String,
    val source: SourcePos,
    val hint: String? = null,
) {
    val severity: Severity get() = code.severity
}
