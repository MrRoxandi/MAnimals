package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.GoalController
import dev.roxandi.manimals.core.behavior.BehaviorEffects
import dev.roxandi.manimals.core.time.SystemNanoClock
import dev.roxandi.manimals.modules.BuiltinModules
import org.bukkit.Location
import org.bukkit.entity.Chicken
import org.bukkit.entity.Cow
import org.bukkit.entity.Entity
import org.bukkit.entity.Goat
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.entity.Sheep
import org.bukkit.event.entity.CreatureSpawnEvent
import org.bukkit.util.Vector
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.ChickenMock
import org.mockbukkit.mockbukkit.entity.CowMock
import org.mockbukkit.mockbukkit.entity.EntityMock
import org.mockbukkit.mockbukkit.entity.GoatMock
import org.mockbukkit.mockbukkit.entity.SheepMock
import org.mockbukkit.mockbukkit.world.WorldMock
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer
import kotlin.io.path.createDirectories

// A player at this place keeps every animal of the pen at full detail.
private const val EYE_X = 0.0
private const val EYE_Y = 100.0

private const val WARMUP_TICKS = 200
private const val MEASURED_TICKS = 600
private const val PEN_SIZE = 100
private const val PEN_SPACING = 256.0
private const val NANOS_PER_MS = 1_000_000.0

// MockBukkit throws on the vanilla despawn flag, so the bodies of the test keep it themselves.
private class FarmChicken(
    server: ServerMock,
) : ChickenMock(server, UUID.randomUUID()) {
    override fun setRemoveWhenFarAway(remove: Boolean) = Unit

    override fun getRemoveWhenFarAway(): Boolean = false
}

private class FarmCow(
    server: ServerMock,
) : CowMock(server, UUID.randomUUID()) {
    override fun setRemoveWhenFarAway(remove: Boolean) = Unit

    override fun getRemoveWhenFarAway(): Boolean = false
}

private class FarmSheep(
    server: ServerMock,
) : SheepMock(server, UUID.randomUUID()) {
    override fun setRemoveWhenFarAway(remove: Boolean) = Unit

    override fun getRemoveWhenFarAway(): Boolean = false
}

private class FarmGoat(
    server: ServerMock,
) : GoatMock(server, UUID.randomUUID()) {
    override fun setRemoveWhenFarAway(remove: Boolean) = Unit

    override fun getRemoveWhenFarAway(): Boolean = false
}

/** The effects of the test world: the decisions of the behavior are measured, the movement and the sounds are not. */
internal object NoEffects : BehaviorEffects {
    override fun sound(
        at: Location,
        sound: String,
        volume: Float,
        pitch: Float,
    ) = Unit

    override fun particles(
        at: Location,
        particle: String,
        count: Int,
    ): Boolean = false

    override fun emote(
        entity: Entity,
        text: String,
        ticks: Long,
    ) = Unit

    override fun message(
        player: Player,
        text: String,
    ) = Unit

    override fun actionbar(
        player: Player,
        text: String,
    ) = Unit

    override fun command(line: String) = Unit

    override fun walk(
        mob: Mob,
        to: Location,
        speed: Double,
    ) = Unit

    override fun halt(mob: Mob) = Unit

    override fun look(
        mob: Mob,
        at: Location,
    ) = Unit

    override fun push(
        entity: Entity,
        velocity: Vector,
    ) = Unit

    override fun drive(
        mob: Mob,
        active: () -> Boolean,
        tick: () -> Unit,
    ): () -> Unit = {}
}

/** A world that spawns the bodies of the farm without the despawn flag that MockBukkit does not implement. */
internal class FarmWorld(
    private val server: ServerMock,
) : WorldMock() {
    override fun <T : Entity> spawn(
        location: Location,
        clazz: Class<T>,
        function: Consumer<in T>?,
        reason: CreatureSpawnEvent.SpawnReason,
    ): T {
        val body: EntityMock =
            when (clazz) {
                org.bukkit.entity.Pig::class.java -> {
                    object : org.mockbukkit.mockbukkit.entity.PigMock(server, UUID.randomUUID()) {
                        override fun setRemoveWhenFarAway(remove: Boolean) = Unit

                        override fun setVisibleByDefault(visible: Boolean) = Unit
                    }
                }

                org.bukkit.entity.Cat::class.java -> {
                    object : org.mockbukkit.mockbukkit.entity.CatMock(server, UUID.randomUUID()) {
                        override fun setRemoveWhenFarAway(remove: Boolean) = Unit

                        override fun isLeashed() = false

                        override fun getTrackedBy() = emptySet<org.bukkit.entity.Player>()

                        override fun getWidth() = 0.6

                        override fun getHeight() = 0.8
                    }
                }

                Chicken::class.java -> {
                    FarmChicken(server)
                }

                Cow::class.java -> {
                    FarmCow(server)
                }

                Sheep::class.java -> {
                    FarmSheep(server)
                }

                Goat::class.java -> {
                    FarmGoat(server)
                }

                else -> {
                    return super.spawn(location, clazz, function, reason)
                }
            }
        body.location = location
        val entity = clazz.cast(body)
        function?.accept(entity)
        server.registerEntity(body)
        val event = CreatureSpawnEvent(body as LivingEntity, reason)
        server.pluginManager.callEvent(event)
        if (event.isCancelled) body.remove()
        return entity
    }
}

/** Every pen has its own nearby player. The simulation still uses the shipping turn budget. */
class LoadTest {
    @TempDir
    lateinit var root: Path

    @Test
    @Tag("loadTest")
    fun `farm animals stay under the tick target`() {
        // Grow the same farm: the coroutine dispatcher retains the first mock server's executor.
        val pens = if (System.getProperty("manimals.largeFarm").toBoolean()) 10 else 1
        val server = MockBukkit.mock()
        try {
            val folder = root.resolve("pens-$pens").createDirectories()
            installExamples(folder.toFile())
            val failure = AtomicReference<String>()
            val core =
                MAnimalsCore(
                    MockBukkit.createMockPlugin("MAnimals"),
                    folder,
                    goals = GoalController { _, _ -> },
                    effects = NoEffects,
                    log = { message ->
                        if ("cannot prepare behavior" in message ||
                            "failed:" in message ||
                            "RejectedExecution" in message
                        ) {
                            failure.compareAndSet(null, message)
                        }
                    },
                )
            core.onLoad(BuiltinModules.modules(core, folder))
            core.onEnable()

            val world = FarmWorld(server).also(server::addWorld)
            try {
                repeat(pens) { pen ->
                    val center = EYE_X + pen * PEN_SPACING
                    server.addPlayer("tester$pen").teleport(Location(world, center, EYE_Y, 0.0))
                    populate(core, world, center)
                    if (pen == 0) sample(core.animals() as AnimalBinder, PEN_SIZE, 20.0)
                }
                if (pens > 1) sample(core.animals() as AnimalBinder, pens * PEN_SIZE, 40.0)
            } finally {
                core.onDisable()
            }
            failure.get()?.let { error(it) }
        } finally {
            MockBukkit.unmock()
        }
    }

    private fun populate(
        core: MAnimalsCore,
        world: FarmWorld,
        center: Double,
    ) {
        val species = listOf("chicken", "cow", "sheep", "goat", "duck")
        species.forEachIndexed { row, id ->
            repeat(PEN_SIZE / species.size) { index ->
                val x = center + (index % 5) * 2.0 - 4.0 + row
                val z = (index / 5) * 2.0 - 4.0 - row
                checkNotNull(core.spawner().spawn(NamespacedId.of(id), Location(world, x, EYE_Y, z))) { id }
            }
        }
    }

    private fun sample(
        binder: AnimalBinder,
        count: Int,
        target: Double,
    ) {
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler
        val clock = SystemNanoClock()
        repeat(WARMUP_TICKS) { scheduler.performTicks(1) }
        var served = 0
        val simulation = DoubleArray(MEASURED_TICKS)
        val ticks =
            DoubleArray(MEASURED_TICKS) { index ->
                val start = clock.nanos()
                scheduler.performTicks(1)
                val elapsed = clock.nanos() - start
                simulation[index] = binder.lastMillis()
                served += binder.lastServed
                elapsed / NANOS_PER_MS
            }
        check(binder.lodCounts() == mapOf(Lod.FULL to count)) { "unexpected levels: ${binder.lodCounts()}" }
        check(served >= count) { "only $served turns for $count animals" }
        println(
            "MAnimals: $count animals, $MEASURED_TICKS ticks, $served turns, " +
                "simulation mean ${simulation.average()} ms, mock mean ${ticks.average()} ms, max ${ticks.max()} ms",
        )
        val average = if (count == PEN_SIZE) simulation.average() else ticks.average()
        check(average <= target) { "average $average ms per tick is above the $target ms target" }
    }
}
