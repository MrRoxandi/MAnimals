package dev.roxandi.manimals.engine.config

typealias SourcePos = dev.roxandi.quill.core.SourcePos
typealias RawNode = dev.roxandi.quill.core.RawNode
typealias ScalarType = dev.roxandi.quill.core.ScalarType
typealias ScalarNode = dev.roxandi.quill.core.ScalarNode
typealias ListNode = dev.roxandi.quill.core.ListNode
typealias MapEntry = dev.roxandi.quill.core.MapEntry
typealias MapNode = dev.roxandi.quill.core.MapNode

data class YamlResult(
    val root: RawNode?,
    val diagnostics: List<Diagnostic>,
)

object YamlLoader {
    fun load(
        file: String,
        text: String,
    ): YamlResult {
        val result =
            dev.roxandi.quill.core.YamlLoader
                .load(file, text)
        return YamlResult(
            result.root,
            result.diagnostics.map {
                Diagnostic(DiagnosticCode.YAML_SYNTAX, it.message, it.pos, it.hint)
            },
        )
    }
}
