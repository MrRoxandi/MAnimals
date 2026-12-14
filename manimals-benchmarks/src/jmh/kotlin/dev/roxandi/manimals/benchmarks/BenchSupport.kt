package dev.roxandi.manimals.benchmarks

import dev.roxandi.manimals.engine.behavior.BehaviorCompiler
import dev.roxandi.manimals.engine.behavior.BehaviorRegistries
import dev.roxandi.manimals.engine.behavior.BehaviorWord
import dev.roxandi.manimals.engine.behavior.BehaviorWordRegistry
import dev.roxandi.manimals.engine.behavior.CompiledBehavior
import dev.roxandi.manimals.engine.behavior.WordArgsBuilder
import dev.roxandi.manimals.engine.behavior.wordSchema
import dev.roxandi.manimals.engine.config.ValueType
import dev.roxandi.manimals.engine.expr.ExpressionCompiler
import dev.roxandi.manimals.engine.expr.FunctionRegistry
import dev.roxandi.manimals.engine.time.GameClock
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.PatchApplier
import dev.roxandi.quill.core.YamlLoader

/** Compiles a behavior for a benchmark; the registries hold only the words the benchmark texts use. */
internal fun benchmarkBehavior(text: String): CompiledBehavior {
    val loaded = YamlLoader.load("behaviors/bench.yml", text.trimIndent())
    check(loaded.diagnostics.isEmpty()) { loaded.diagnostics.toString() }
    val diagnostics = mutableListOf<dev.roxandi.manimals.engine.config.Diagnostic>()
    val none = BehaviorWordRegistry { false }
    val mechanics =
        BehaviorWordRegistry {
            false
        }.apply { register(BehaviorWord("sound", wordSchema { optional("s", ValueType.TEXT) })) }
    val events =
        BehaviorWordRegistry { false }.apply {
            register(BehaviorWord("petted"))
            register(BehaviorWord("damaged"))
            register(BehaviorWord("timeout"))
        }
    val clock =
        object : GameClock {
            override val tick = 0L
        }
    val compiler =
        BehaviorCompiler(
            emptyMap(),
            BehaviorRegistries(mechanics, none, events, none),
            ExpressionCompiler(FunctionRegistry { false }, clock) {},
            PatchApplier(emptyList(), DiagnosticSink()),
        )
    return checkNotNull(
        compiler.compile("bench", loaded.root as MapNode, emptyMap(), null, diagnostics),
    ) { diagnostics.toString() }
}
