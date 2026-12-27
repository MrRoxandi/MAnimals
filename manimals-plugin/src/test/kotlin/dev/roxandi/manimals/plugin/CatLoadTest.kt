package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.AnimalCommandCompleted
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.PetCommandExecution
import dev.roxandi.manimals.api.PetCommandResult
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.GoalController
import dev.roxandi.manimals.engine.random.SeededRandom
import dev.roxandi.manimals.modules.BuiltinModules
import dev.roxandi.manimals.modules.ownership.OwnershipModule
import org.bukkit.Location
import org.bukkit.entity.Cat
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.opentest4j.TestAbortedException
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

internal fun mockWorkload(run: (ServerMock, FarmWorld) -> Unit) {
    val server =
        MockBukkit.mock(
            object : ServerMock() {
                override fun isOwnedByCurrentRegion(entity: Entity) = true

                override fun isOwnedByCurrentRegion(
                    world: org.bukkit.World,
                    chunkX: Int,
                    chunkZ: Int,
                ) = true
            },
        )
    try {
        val runtime = Runtime.getRuntime()
        println(
            "LOAD java=${Runtime.version()} cpus=${runtime.availableProcessors()} " +
                "heapMax=${runtime.maxMemory()} seed=17",
        )
        run(server, FarmWorld(server).also(server::addWorld))
    } catch (failure: TestAbortedException) {
        throw AssertionError("Incomplete MockBukkit workload", failure)
    } finally {
        MockBukkit.unmock()
    }
}

@Tag("workload")
class CatLoadTest : Listener {
    private var completed: UUID? = null

    @EventHandler
    fun completion(event: AnimalCommandCompleted) {
        completed = event.commandId
    }

    @Test
    fun `compare vanilla and growing active populations`() =
        mockWorkload { server, world ->
            world.loadChunk(0, 0)
            val owner = server.addPlayer()
            val center = Location(world, 8.5, 100.0, 8.5)
            owner.teleport(center)
            val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
            scheduler.performTicks(WARMUP_TICKS.toLong())
            val empty = Window("empty").run()
            val vanilla = world.spawn(center, Cat::class.java)
            scheduler.performTicks(WARMUP_TICKS.toLong())
            val base = Window("vanillaCat").run()
            vanilla.remove()
            val plugin = MockBukkit.createMockPlugin("MAnimals")
            owner.addAttachment(plugin, "manimals.animals", true)
            server.pluginManager.registerEvents(this, plugin)
            val failure = AtomicReference<String>()
            val goals = GoalController { _, _ -> }
            val core =
                MAnimalsCore(plugin, random = SeededRandom(17), goals = goals, effects = NoEffects) {
                    if ("failed" in it || "cannot prepare" in it || "RejectedExecution" in it) {
                        failure.compareAndSet(null, it)
                    }
                }
            core.timings.enabled = true
            core.onLoad(
                BuiltinModules.modules(core, plugin.dataFolder.toPath()) + tamingModule(plugin, core) +
                    OwnershipModule(core, plugin) + petModule(plugin, core),
            )
            core.onEnable()
            try {
                val binder = core.animals() as AnimalBinder
                val cat = NamespacedId.of("cat")
                checkNotNull(core.ownerIndex()).of(owner.uniqueId)
                scheduler.performTicks(5)
                val first = checkNotNull(core.spawner().spawnProfile(cat, center, "companion"))
                check(checkNotNull(core.taming()).tame(first, owner.uniqueId, "feeding"))
                var active = 1
                for (count in listOf(1, 50, 150, 300)) {
                    while (active < count) {
                        val at = center.clone().add(active % 16 - 8.0, 0.0, active / 16 - 8.0)
                        checkNotNull(core.spawner().spawn(cat, at))
                        active++
                    }
                    scheduler.performTicks(WARMUP_TICKS.toLong())
                    val measured = Window("cat$count", core).run()
                    check(binder.lodCounts() == mapOf(Lod.FULL to count)) { binder.lodCounts() }
                    println(
                        "LOAD cat$count meanDeltaMs empty=${measured.mockMean - empty.mockMean} " +
                            "vanilla=${measured.mockMean - base.mockMean}",
                    )
                    commands(core, owner, first.id, count)
                }
            } finally {
                core.onDisable()
            }
            failure.get()?.let { error(it) }
        }

    private fun commands(
        core: MAnimalsCore,
        owner: Player,
        id: UUID,
        count: Int,
    ) {
        val pet = checkNotNull(core.pet())
        val ticks = LongArray(20)
        val nanos = LongArray(ticks.size)
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
        repeat(ticks.size) { i ->
            val live = checkNotNull(core.animals().loaded(id))
            val start = timer.nanos()
            val ticket = pet.submit(live, owner.uniqueId, if (i % 2 == 0) "sit" else "stay")
            check(ticket is PetCommandResult.Accepted) { ticket }
            while (completed != ticket.commandId && ticks[i] < 200) {
                scheduler.performOneTick()
                ticks[i]++
            }
            nanos[i] = timer.nanos() - start
            check(completed == ticket.commandId)
            check(ticket.execution == PetCommandExecution.EXECUTED) { ticket.execution }
        }
        println("LOAD cat$count commandN=${ticks.size} ticks=${quantiles(ticks)} ns=${quantiles(nanos)}")
    }
}
