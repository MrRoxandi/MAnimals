package dev.roxandi.manimals.testkit

import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.behavior.BehaviorHost
import dev.roxandi.manimals.engine.behavior.BehaviorRuntime
import dev.roxandi.manimals.engine.behavior.Call
import dev.roxandi.manimals.engine.behavior.CompiledBehavior
import dev.roxandi.manimals.engine.behavior.Intent

private const val SATISFACTION = 100.0

/**
 * Several animals on one virtual clock with fake needs, emotions and character. It is the host of the
 * runtimes: it applies their intents, delivers signals on the next tick and writes a journal of every region whose
 * path changed, which is what the golden scenarios compare. No world, no Bukkit.
 */
@Suppress("TooManyFunctions", "ReturnCount")
class SimWorld(
    val clock: VirtualClock = VirtualClock(),
    private val seed: Long = 1,
) {
    /** One line per change: `t=<tick> <animal> <region>: <from> -> <to>`. */
    val journal = mutableListOf<String>()

    /** Warnings of the runtimes, prefixed with the animal. */
    val warnings = mutableListOf<String>()

    private val animals = LinkedHashMap<String, SimAnimal>()

    class SimAnimal internal constructor(
        val name: String,
        internal var behavior: CompiledBehavior,
        val runtime: BehaviorRuntime,
        val values: MutableMap<String, Any?>,
        internal var paths: Map<String, String?>,
    )

    fun add(
        name: String,
        behavior: CompiledBehavior,
        values: Map<String, Any?> = emptyMap(),
    ): SimAnimal {
        require(name !in animals) { "there is already an animal $name" }
        val fake = LinkedHashMap(values)
        val host =
            object : BehaviorHost {
                override fun value(
                    name: String,
                    args: List<Any>,
                ): Any? = fake[key(name, args)]

                override fun warn(message: String) {
                    warnings += "$name: $message"
                }
            }
        val runtime = BehaviorRuntime(behavior, clock, SeededRandom(seed + animals.size), host)
        val paths = behavior.regions.associate { it.name to runtime.activePath(it.name) }
        val animal = SimAnimal(name, behavior, runtime, fake, paths)
        animals[name] = animal
        paths.forEach { (region, path) -> journal += "t=${clock.tick} $name $region: - -> $path" }
        return animal
    }

    fun animal(name: String): SimAnimal = animals[name] ?: throw IllegalArgumentException("there is no animal $name")

    /** Moves one animal to a new graph (R-BHV-21); the journal shows the change on the next tick. */
    fun rebind(
        name: String,
        behavior: CompiledBehavior,
    ) {
        val animal = animal(name)
        animal.runtime.rebind(behavior)
        animal.behavior = behavior
    }

    /** One tick of the world: every animal decides, then the intents are applied. */
    fun tick(events: Map<String, List<BehaviorEvent>> = emptyMap()) {
        clock.advanceTicks(1)
        val results = animals.values.map { it to it.runtime.tick(events[it.name].orEmpty()) }
        results.forEach { (animal, intents) -> apply(animal, intents) }
        results.forEach { (animal, _) -> record(animal) }
    }

    fun ticks(count: Int) {
        repeat(count) { tick() }
    }

    /** Sends an event to one animal, as the world does. */
    fun send(
        name: String,
        event: BehaviorEvent,
    ) {
        animal(name).runtime.receive(event)
    }

    fun text(): String = journal.joinToString("\n", postfix = if (journal.isEmpty()) "" else "\n")

    private fun record(animal: SimAnimal) {
        animal.behavior.regions.forEach { region ->
            val path = animal.runtime.activePath(region.name)
            val old = animal.paths[region.name]
            if (path != old) {
                journal += "t=${clock.tick} ${animal.name} ${region.name}: $old -> $path"
                animal.paths = animal.paths + (region.name to path)
            }
        }
    }

    private fun apply(
        sender: SimAnimal,
        intents: List<Intent>,
    ) {
        intents.forEach { intent ->
            if (intent is Intent.Action) apply(sender, intent.call, intent.targeter)
        }
    }

    private fun apply(
        sender: SimAnimal,
        call: Call,
        targeter: Call?,
    ) {
        val targets = targets(sender, targeter)
        when (call.name) {
            "signal" -> {
                val signal = call.args["name"] as? String ?: return
                targets.forEach { it.runtime.receive(BehaviorEvent("signal", mapOf("name" to signal))) }
            }

            "need" -> {
                val need = call.args["type"] as? String ?: return
                val add = (call.args["add"] as? Number)?.toDouble() ?: return
                // The mechanic adds satisfaction 0…100; need(x) reads how sharp the need is.
                targets.forEach { add(it, "need($need)", -add / SATISFACTION) }
            }

            "emotion" -> {
                val emotion = call.args["type"] as? String ?: return
                val add = (call.args["add"] as? Number)?.toDouble() ?: return
                targets.forEach { add(it, "emotion($emotion)", add) }
            }

            else -> {
            }
        }
    }

    private fun add(
        animal: SimAnimal,
        key: String,
        delta: Double,
    ) {
        val value = (animal.values[key] as? Number)?.toDouble() ?: 0.0
        animal.values[key] = (value + delta).coerceIn(0.0, 1.0)
    }

    private fun targets(
        sender: SimAnimal,
        targeter: Call?,
    ): List<SimAnimal> =
        when (targeter?.name) {
            null, "self" -> listOf(sender)
            "herd" -> animals.values.filter { it !== sender }
            else -> emptyList()
        }

    private fun key(
        name: String,
        args: List<Any>,
    ): String = if (args.isEmpty()) name else "$name(${args.joinToString()})"
}
