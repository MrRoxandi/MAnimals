package dev.roxandi.manimals.engine.config

enum class Severity { ERROR, WARNING }

enum class DiagnosticCode(
    val id: String,
    val severity: Severity,
) {
    YAML_SYNTAX("MA-CFG-001", Severity.ERROR),
    ID_MISMATCH("MA-CFG-002", Severity.ERROR),
    IGNORED_FILE("MA-CFG-003", Severity.WARNING),
    EXTENDS_CYCLE("MA-CFG-010", Severity.ERROR),
    UNKNOWN_PARAM("MA-CFG-011", Severity.ERROR),
    UNUSED_PARAM("MA-CFG-012", Severity.WARNING),
    WRONG_VALUE("MA-CFG-021", Severity.ERROR),
    SKIPPED_PATCH("MA-CFG-041", Severity.WARNING),
    UNKNOWN_KEY("MA-CFG-020", Severity.WARNING),
    MISSING_KEY("MA-CFG-022", Severity.ERROR),
    IGNORED_MEAN("MA-CFG-023", Severity.WARNING),
    MISSING_PLUGIN("MA-CFG-030", Severity.WARNING),
    NO_SEASONS("MA-CFG-031", Severity.WARNING),
    PACK_REQUIRES("MA-CFG-040", Severity.ERROR),
    UNKNOWN_NAME("MA-EXP-001", Severity.ERROR),
    UNKNOWN_ARGUMENT("MA-EXP-002", Severity.ERROR),
    FORBIDDEN_EXPRESSION("MA-EXP-010", Severity.ERROR),
    UNKNOWN_TARGET("MA-BHV-010", Severity.ERROR),
    UNKNOWN_ACTION("MA-BHV-011", Severity.ERROR),
    MISSING_ANIMATION("MA-BHV-012", Severity.WARNING),
    INSTANT_CYCLE("MA-BHV-020", Severity.ERROR),
    UNREACHABLE_STATE("MA-BHV-030", Severity.WARNING),
    DEAD_END("MA-BHV-031", Severity.WARNING),
    ABSTRACT_STATE("MA-BHV-040", Severity.ERROR),
    NO_RENDER("MA-COS-001", Severity.ERROR),
    MISSING_BONE("MA-COS-010", Severity.ERROR),
    SKIN_BONES("MA-COS-020", Severity.WARNING),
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
