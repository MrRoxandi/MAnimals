package dev.roxandi.manimals.benchmarks

import dev.roxandi.manimals.engine.behavior.BehaviorHost
import dev.roxandi.manimals.engine.behavior.BehaviorRuntime
import dev.roxandi.manimals.engine.behavior.Intent
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.manimals.testkit.VirtualClock
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.BenchmarkMode
import org.openjdk.jmh.annotations.Level
import org.openjdk.jmh.annotations.Mode
import org.openjdk.jmh.annotations.OutputTimeUnit
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State
import org.openjdk.jmh.annotations.TearDown
import org.openjdk.jmh.infra.Blackhole
import java.util.concurrent.TimeUnit

private const val GRAZER =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            choose:
              every: 40t
              noise: 0.05
              options:
                - graze: need(hunger) * 1.2
                - seek_water: need(thirst) * 1.3
                - rest: 0.25
                - wander: 0.2
          graze:
            after: 20s -> ^idle
          seek_water:
            after: 10s -> ^idle
          rest:
            after: 2m -> ^idle
          wander:
            after: 10s -> ^idle
        interrupts:
          - on: damaged -> ^idle
      mood:
        initial: calm
        states:
          calm: {}
          fear: {}
        transitions:
          - on: damaged -> fear
          - after: 1m -> calm
      posture:
        initial: stand
        states:
          stand: {}
          lie: {}
        transitions:
          - when: activity in [rest] -> lie
          - when: '!(activity in [rest]) -> stand'
    """

private const val CHOOSE =
    """
    regions:
      activity:
        initial: idle
        states:
          idle:
            choose:
              every: 1t
              threshold: 0.9
              noise: 0
              options:
                - a: need(hunger)
                - b: need(thirst)
                - c: need(energy)
                - d: 0.5 + state_time / 60s
                - e: 0.4
                - f: 0.3
                - g: 0.2
                - h: 0.1
          a: {}
          b: {}
          c: {}
          d: {}
          e: {}
          f: {}
          g: {}
          h: {}
    """

private object BenchHost : BehaviorHost {
    override fun value(
        name: String,
        args: List<Any>,
    ): Any? =
        when (name) {
            "need" -> 0.6
            "activity" -> "idle"
            "mood" -> "calm"
            "posture" -> "stand"
            "state_time" -> 40.0
            else -> 0.5
        }

    override fun warn(message: String) = Unit
}

/** The tick of one animal of the grazer shape at virtual time. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
open class TickBenchmark {
    private lateinit var clock: VirtualClock
    private lateinit var runtime: BehaviorRuntime

    @Setup(Level.Iteration)
    fun setup() {
        clock = VirtualClock()
        runtime = BehaviorRuntime(benchmarkBehavior(GRAZER), clock, SeededRandom(1), BenchHost)
    }

    @Benchmark
    fun tick(): List<Intent> {
        clock.advanceTicks(1)
        return runtime.tick()
    }
}

/** One operation advances all 1,000 independent brains on one thread, without the server tick budget. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
open class HerdBenchmark {
    private lateinit var clock: VirtualClock
    private lateinit var animals: Array<BehaviorRuntime>

    @Setup(Level.Iteration)
    fun setup() {
        clock = VirtualClock()
        val behavior = benchmarkBehavior(GRAZER)
        animals = Array(HERD_SIZE) { BehaviorRuntime(behavior, clock, SeededRandom(it.toLong()), BenchHost) }
    }

    @Benchmark
    fun tick(results: Blackhole) {
        clock.advanceTicks(1)
        for (animal in animals) results.consume(animal.tick())
    }

    private companion object {
        const val HERD_SIZE = 1_000
    }
}

/** The utility choice of eight candidates, evaluated every tick. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
open class ChooseBenchmark {
    private lateinit var clock: VirtualClock
    private lateinit var runtime: BehaviorRuntime
    private lateinit var steady: BehaviorRuntime

    @Setup(Level.Iteration)
    fun setup() {
        clock = VirtualClock()
        runtime = BehaviorRuntime(benchmarkBehavior(CHOOSE), clock, SeededRandom(1), BenchHost)
        // The baseline enters d after 480 ticks and never chooses again. Keep it comparable.
        val bounded = CHOOSE.replace("state_time / 60s", "need(hunger) / 60s")
        steady = BehaviorRuntime(benchmarkBehavior(bounded), clock, SeededRandom(1), BenchHost)
        steady.tick()
    }

    @TearDown(Level.Iteration)
    fun checkChoice() {
        check(steady.activePath("activity")?.endsWith("idle") == true)
    }

    @Benchmark
    fun eightCandidates(): List<Intent> {
        clock.advanceTicks(1)
        return steady.tick()
    }

    @Benchmark
    fun choose(): List<Intent> {
        clock.advanceTicks(1)
        return runtime.tick()
    }
}
