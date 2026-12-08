package dev.roxandi.manimals.engine.behavior

import dev.roxandi.manimals.engine.config.Severity
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.manimals.testkit.VirtualClock
import org.junit.jupiter.api.Assertions.assertEquals

/** Compiles a behavior for the runtime tests and fails on any error. */
internal fun runtimeBehavior(
    text: String,
    id: String = "runtime",
): CompiledBehavior {
    val test = BehaviorTest(additions = mapOf(id to text))
    val behavior = test.compileText(id, text)
    assertEquals(
        emptyList<String>(),
        test.diagnostics.filter { it.severity == Severity.ERROR }.map { "${it.code.id} ${it.source}: ${it.message}" },
        "the behavior must compile",
    )
    return checkNotNull(behavior) { "the behavior did not compile" }
}

/**
 * One animal on a virtual clock. [values] are what expressions read, keyed the way [FakeContext] does it:
 * `need(hunger)`, `emotion(fear)` or a bare word such as `bravery`.
 */
internal class RuntimeHarness(
    text: String,
    seed: Long = 1,
    snapshot: BehaviorSnapshot? = null,
    val values: MutableMap<String, Any?> = LinkedHashMap(),
    waits: Map<String, Long> = emptyMap(),
) {
    val clock = VirtualClock()
    val warnings = mutableListOf<String>()
    val behavior: CompiledBehavior = runtimeBehavior(text)

    private val host =
        object : BehaviorHost {
            override fun value(
                name: String,
                args: List<Any>,
            ): Any? = values[key(name, args)]

            override fun warn(message: String) {
                warnings += message
            }

            override fun animationWait(name: String): Long = waits[name] ?: 0
        }

    val runtime = BehaviorRuntime(behavior, clock, SeededRandom(seed), host, snapshot)

    /** Advances the clock by one tick and runs the behavior with [events]. */
    fun tick(vararg events: BehaviorEvent): List<Intent> {
        clock.advanceTicks(1)
        return runtime.tick(events.toList())
    }

    fun ticks(count: Int): List<Intent> {
        val result = ArrayList<Intent>()
        repeat(count) { result += tick() }
        return result
    }

    fun path(region: String = "activity"): String? = runtime.activePath(region)

    companion object {
        fun key(
            name: String,
            args: List<Any>,
        ): String = if (args.isEmpty()) name else "$name(${args.joinToString()})"
    }
}

internal fun sound(intents: List<Intent>): List<String> =
    intents.mapNotNull { intent ->
        val action = intent as? Intent.Action ?: return@mapNotNull null
        if (action.call.name == "sound") action.call.args["s"] as? String else null
    }

internal fun animations(intents: List<Intent>): List<String> = intents.mapNotNull { (it as? Intent.Animation)?.name }
