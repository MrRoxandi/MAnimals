package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.NavigationLimits
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.time.Phase
import dev.roxandi.manimals.core.time.SystemNanoClock
import org.bukkit.entity.Display
import org.mockbukkit.mockbukkit.MockBukkit
import java.lang.management.ManagementFactory
import kotlin.math.ceil

internal const val WARMUP_TICKS = 200
internal const val MEASURED_TICKS = 600
internal const val NANOS_PER_MS = 1_000_000.0
internal val timer = SystemNanoClock()

internal fun quantiles(samples: LongArray): String {
    val sorted = samples.sortedArray()
    return listOf(0.50, 0.95, 0.99).joinToString("/") { sorted[ceil(it * sorted.size).toInt() - 1].toString() }
}

private val collectors = ManagementFactory.getGarbageCollectorMXBeans()

private fun heap() = ManagementFactory.getMemoryMXBean().heapMemoryUsage.used

internal class Window(
    private val name: String,
    private val core: MAnimalsCore? = null,
    val size: Int = MEASURED_TICKS,
) {
    private val server = checkNotNull(MockBukkit.getMock())
    private val binder = core?.animals() as AnimalBinder?
    private val timings = core?.timings
    private val budget = core?.snapshot()?.simulation?.budget
    private val phases = Phase.entries.associateWith { LongArray(size) }
    private val start = Phase.entries.associateWith { timings?.calls(it) ?: 0L }
    private val calls = LongArray(Phase.entries.size)
    private val previous = LongArray(Phase.entries.size) { timings?.nanos(Phase.entries[it]) ?: 0L }
    private val mock = LongArray(size)
    private val initial = core?.navigation()
    private val population = core?.populations()?.metrics()
    private var nav = initial
    private var steps = core?.steeringSteps ?: 0L
    private var models = start.getValue(Phase.MODEL)
    private var maxSteps = 0L
    private var maxSearch = 0L
    private var maxUpdates = 0L
    private var paths = 0
    private var queue = 0
    private var backlog = 0
    private var writes = 0L
    private var tasks = 0
    private var misses = 0
    private var degraded = 0
    private var forced = 0
    private var turns = 0
    private var simulation = 0L

    val mockMean get() = mock.average() / NANOS_PER_MS
    val simulationMean get() = simulation / size / NANOS_PER_MS
    val delta get() = checkNotNull(nav).searches - checkNotNull(initial).searches
    val deferrals get() = checkNotNull(nav).deferred - checkNotNull(initial).deferred

    fun run(before: (Int) -> Unit = {}): Window {
        val memory = heap()
        val collections = collectors.sumOf { it.collectionCount }
        val gc = collectors.sumOf { it.collectionTime }
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
        repeat(size) { tick ->
            // MockBukkit retains every event in a copy-on-write history, including every teleport.
            if (tick % 20 == 0) server.pluginManager.clearEvents()
            before(tick)
            val began = timer.nanos()
            scheduler.performOneTick()
            mock[tick] = timer.nanos() - began
            tasks = maxOf(tasks, scheduler.pendingTasks.size)
            if (core != null) record(tick, core)
        }
        val bytes = heap() - memory
        val count = collectors.sumOf { it.collectionCount } - collections
        val ms = collectors.sumOf { it.collectionTime } - gc
        val entities = server.worlds.flatMap { it.entities }
        println(
            "LOAD $name ticks=$size mockNs=${quantiles(mock)} meanMs=$mockMean maxNs=${mock.max()} " +
                "heapDeltaBytes=$bytes gc=$count/${ms}ms entities=${entities.size} " +
                "displays=${entities.count { it is Display }} scheduledMax=$tasks",
        )
        if (core != null) report(core)
        return this
    }

    private fun record(
        index: Int,
        runtime: MAnimalsCore,
    ) {
        val recorder = runtime.timings
        for ((phase, samples) in phases) {
            val value = recorder.nanos(phase)
            if (index == size - 1) calls[phase.ordinal] = recorder.calls(phase) - start.getValue(phase)
            samples[index] = value - previous[phase.ordinal]
            previous[phase.ordinal] = value
        }
        val current = runtime.populations().metrics()
        val limit = checkNotNull(budget)
        val served = checkNotNull(binder).lastServed
        turns += served
        simulation += current.simulationNanos
        if (current.simulationNanos >= limit.maxMillis * NANOS_PER_MS) misses++
        if (current.degraded) degraded++
        if (served > limit.maxAnimals) forced++
        queue = maxOf(queue, current.pending)
        backlog = maxOf(backlog, current.backlog)
        writes = maxOf(writes, recorder.waiting)
        val updated = recorder.calls(Phase.MODEL)
        maxUpdates = maxOf(maxUpdates, updated - models)
        models = updated
        check(maxUpdates <= limit.maxAnimals)
        val next = runtime.navigation()
        val prior = checkNotNull(nav)
        maxSteps = maxOf(maxSteps, runtime.steeringSteps - steps)
        maxSearch = maxOf(maxSearch, next.searches - prior.searches)
        paths = maxOf(paths, next.pending)
        check(maxSteps <= NavigationLimits.STEPS && maxSearch <= NavigationLimits.SEARCHES)
        check(next.flockScans - prior.flockScans <= NavigationLimits.FLOCKS)
        steps = runtime.steeringSteps
        nav = next
    }

    private fun report(runtime: MAnimalsCore) {
        val metrics = runtime.populations().metrics()
        val before = checkNotNull(population)
        val scans = checkNotNull(nav).flockScans - checkNotNull(initial).flockScans
        val skipped = checkNotNull(nav).flockDeferred - checkNotNull(initial).flockDeferred
        val phasesNs =
            phases.entries.joinToString(" ") { (phase, samples) ->
                "$phase=${quantiles(samples)}:${calls[phase.ordinal]}"
            }
        val waits = phases.getValue(Phase.DB_WAIT)
        val dbCalls = calls[Phase.DB_WAIT.ordinal]
        if (dbCalls > 0) println("LOAD $name dbWaitMeanNs=${waits.sum() / dbCalls} dbWaitMaxTickNs=${waits.max()}")
        println("LOAD $name nsPerTick:calls $phasesNs")
        println(
            "LOAD $name lod=${binder?.lodCounts()} turns=$turns simulationMeanMs=$simulationMean " +
                "overMs=$misses overCount=$forced degraded=$degraded backlogMax=$backlog dbWaitingMax=$writes " +
                "populationQueueMax=$queue admissions=${metrics.admitted - before.admitted} " +
                "retired=${metrics.retired - before.retired} skipped=${metrics.skipped - before.skipped} " +
                "updatesMax=$maxUpdates stepsMax=$maxSteps searchesMax=$maxSearch searches=$delta " +
                "searchesPerGameSecond=${delta * 20.0 / size} deferred=$deferrals pendingMax=$paths " +
                "pendingEnd=${nav?.pending} scans=$scans flockDeferred=$skipped",
        )
        check(calls[Phase.TICK.ordinal] == size.toLong())
        check(turns >= checkNotNull(binder).lodCounts().values.sum())
    }
}
