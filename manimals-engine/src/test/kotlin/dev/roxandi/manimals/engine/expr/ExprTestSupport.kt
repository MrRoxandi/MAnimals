package dev.roxandi.manimals.engine.expr

import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.MapNode
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.engine.config.YamlLoader
import dev.roxandi.manimals.engine.random.RandomSource
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.manimals.testkit.VirtualClock

internal val AT = SourcePos("species/horse.yml", 3, 7)

/** Values of one animal by the text of the call, such as `need(hunger)`. */
internal class FakeContext(
    private val values: Map<String, Any?> = emptyMap(),
    override val random: RandomSource = SeededRandom(1),
) : ConditionContext {
    val asked = mutableListOf<String>()

    override fun value(
        name: String,
        args: List<Any>,
    ): Any? {
        val key = if (args.isEmpty()) name else "$name(${args.joinToString()})"
        asked += key
        return values[key]
    }
}

internal fun testRegistry() =
    FunctionRegistry { it == "WorldGuard" || it == PLACEHOLDER_API }.apply {
        vocabulary("need", listOf("hunger", "thirst", "energy"))
        vocabulary("emotion", listOf("fear", "anger"))
        register(FunctionSignature("region", listOf(ArgType.Name("region")), ExprType.BOOL, plugin = "WorldGuard"))
        register(FunctionSignature("flag", emptyList(), ExprType.BOOL))
        register(FunctionSignature("brave", emptyList(), ExprType.BOOL))
    }

internal val TEST_CURVES =
    readCurves(
        YamlLoader.load("curves.yml", "bite: [[0, 0], [4, 16]]").root as MapNode,
        mutableListOf(),
    )

internal class Compiling {
    val clock = VirtualClock()
    val warnings = mutableListOf<String>()
    val diagnostics = mutableListOf<Diagnostic>()
    val compiler = ExpressionCompiler(testRegistry(), clock, TEST_CURVES) { synchronized(warnings) { warnings += it } }

    fun condition(source: String) = compiler.condition(source, AT, diagnostics)

    fun formula(source: String) = compiler.formula(source, AT, diagnostics)
}
