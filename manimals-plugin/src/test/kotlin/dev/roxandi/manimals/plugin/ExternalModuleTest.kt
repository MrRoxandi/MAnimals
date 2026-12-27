package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalAddon
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.BehaviorState
import dev.roxandi.manimals.api.BehaviorStateType
import dev.roxandi.manimals.api.BehaviorStatus
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.ModuleDataCodec
import dev.roxandi.manimals.api.ModuleRegistration
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.core.animal.read
import org.bukkit.NamespacedKey
import org.bukkit.entity.EntityType
import org.bukkit.entity.Mob
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.PluginDescriptionFile
import org.bukkit.plugin.java.JavaPlugin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockbukkit.mockbukkit.MockBukkit
import java.util.UUID
import java.util.logging.Filter

open class TestAddon :
    JavaPlugin(),
    AnimalAddon {
    lateinit var install: (ModuleRegistration) -> Unit

    override fun registerModules(registration: ModuleRegistration) = install(registration)
}

private object Progress : ModuleDataCodec<Int> {
    override val id = NamespacedId.of("test", "progress")
    override val version = 1
    private val key = NamespacedKey("test", "steps")

    override fun encode(
        value: Int,
        into: PersistentDataContainer,
    ) = into.set(key, PersistentDataType.INTEGER, value)

    override fun decode(
        version: Int,
        from: PersistentDataContainer,
    ) = checkNotNull(from.get(key, PersistentDataType.INTEGER))
}

class ExternalModuleTest {
    private val server = MockBukkit.mock(PetServer())
    private val manager = server.pluginManager
    private val host = manager.loadPlugin(MAnimalsPlugin::class.java) as MAnimalsPlugin
    private val calls = mutableListOf<String>()

    @AfterEach
    fun stop() = MockBukkit.unmock()

    @Suppress("DEPRECATION")
    private fun addon(
        name: String,
        install: (ModuleRegistration) -> Unit,
    ): TestAddon {
        val type = TestAddon::class.java
        val plugin = manager.loadPlugin(type, PluginDescriptionFile(name, "2", type.name), emptyArray()) as TestAddon
        plugin.install = install
        return plugin
    }

    private fun module(
        name: String,
        vararg dependencies: String,
    ) = object : AnimalModule, BehaviorStateType {
        override val id = NamespacedId.of("test", name)
        override val requires = dependencies.map { NamespacedId.of("test", it) }.toSet()

        override fun onLoad(registries: Registries) {
            registries.behaviorStates.register(this)
            if (name == "broken") error("failed after a write")
        }

        override fun create(params: Map<String, String>) = object : BehaviorState {}

        override fun onEnable(snapshot: ContentSnapshot) {
            calls += "enable $name"
            if (name == "bad") error("cannot enable")
        }

        override fun onReload(snapshot: ContentSnapshot) {
            calls += "reload $name"
        }

        override fun onDisable() {
            calls += "disable $name"
            if (name == "bad") error("cannot disable")
        }
    }

    @Test
    fun `failed registration cannot leave a spawn veto before or after provider disable`() {
        val provider =
            addon("Veto") { registration ->
                registration.register(module("veto"))
                // Exercise any public host accessor, including the original getApi, if exposed.
                val accessor =
                    ModuleRegistration::class.java.methods.firstOrNull {
                        it.parameterCount == 0 && MAnimals::class.java.isAssignableFrom(it.returnType)
                    }
                val api =
                    accessor?.invoke(registration) as? MAnimals
                        ?: server.servicesManager.load(MAnimals::class.java)
                api?.profiles()?.restrict { _, _, _ ->
                    calls += "veto"
                    false
                }
                calls += "throw"
                error("registration failed")
            }
        val file = host.dataFolder.resolve("species/probe.yml")
        file.parentFile.mkdirs()
        file.writeText("body: {type: CAT, movement: ground}")
        manager.enablePlugin(host)
        manager.enablePlugin(provider)
        assertNull(host.core.modules.get(NamespacedId.of("test", "veto")))
        val world = FarmWorld(server).also(server::addWorld)

        fun spawn() = host.core.spawner().spawn(NamespacedId.of("probe"), world.spawnLocation)

        val before = spawn()
        manager.disablePlugin(provider)
        val after = spawn()
        assertEquals(listOf("throw"), calls)
        assertNotNull(before)
        assertNotNull(after)
    }

    @Test
    fun `failed callbacks and dependencies cannot leak state or replace another owner's module`() {
        lateinit var retained: ModuleRegistration
        addon("Broken") { it.register(module("broken")) }
        addon("Absent") { it.register(module("absent", "missing")) }
        addon("Cycle") { it.register(module("cycle", "cycle")) }
        addon("Throwing") {
            it.register(module("partial"))
            throw NoClassDefFoundError("missing provider")
        }
        val valid =
            addon("Valid") {
                retained = it
                it.register(module("valid"))
            }
        addon("Duplicate") { it.register(module("valid")) }
        manager.enablePlugin(host)
        manager.enablePlugin(valid)
        assertThrows<IllegalStateException> { retained.register(module("late")) }
        for (name in listOf("broken", "partial", "absent", "cycle", "late")) {
            val id = NamespacedId.of("test", name)
            assertNull(host.core.modules.get(id))
            assertNull(
                host.core.registries.behaviorStates
                    .get(id),
            )
        }
        assertEquals(
            "Valid",
            host.core.modules
                .get(NamespacedId.of("test", "valid"))
                ?.origin
                ?.plugin,
        )
        assertEquals(listOf("enable valid"), calls)
    }

    @Test
    fun `invalid IDs and failed state entry do not run add-on code on later ticks`() {
        addon("Reserved") {
            it.registerState("manimals:test", emptySet(), emptyMap()) { error("reserved") }
        }
        val plugin =
            addon("State") {
                it.registerState("forest:hunt", emptySet(), emptyMap()) {
                    object : BehaviorState {
                        override fun onEnter(
                            animal: Animal,
                            body: Mob,
                        ) {
                            error("no provider")
                        }

                        override fun onTick(
                            animal: Animal,
                            body: Mob,
                        ): BehaviorStatus {
                            calls += "tick"
                            return BehaviorStatus.DONE
                        }
                    }
                }
            }
        manager.enablePlugin(host)
        manager.enablePlugin(plugin)
        assertNull(host.core.modules.get(NamespacedId.of("test")))
        val type =
            checkNotNull(
                host.core.registries.behaviorStates
                    .get(NamespacedId.of("forest", "hunt")),
            )
        val state = type.create(emptyMap())
        val world = checkNotNull(MockBukkit.getMock()).addSimpleWorld("forest")
        val mob = world.spawnEntity(world.spawnLocation, EntityType.CAT) as Mob
        val animal =
            object : Animal {
                override val id = mob.uniqueId
                override val species = NamespacedId.of("cat")
            }
        state.onEnter(animal, mob)
        assertEquals(BehaviorStatus.FAILED, state.onTick(animal, mob))
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `a throwing simulation hook leaves subsequent modules running without flooding the log`() {
        val plugin =
            addon("Simulator") { registration ->
                for (name in listOf("fault", "healthy")) {
                    registration.register(
                        object : AnimalModule {
                            override val id = NamespacedId.of("test", name)

                            override fun onSimulate(turn: SimulationTurn) {
                                if (name == "fault") error("failed turn")
                                calls += name
                            }
                        },
                    )
                }
            }
        manager.enablePlugin(host)
        manager.enablePlugin(plugin)
        val animal =
            object : Animal {
                override val id = UUID(1, 1)
                override val species = NamespacedId.of("cat")
            }
        val turn = SimulationTurn(animal, Lod.FULL, 1)
        val modules =
            host.core.modules
                .all()
                .filter { it.origin != null }
        val warnings = mutableListOf<String>()
        plugin.logger.filter =
            Filter {
                warnings += it.message
                true
            }
        repeat(3) { modules.forEach { it.onSimulate(turn) } }
        manager.disablePlugin(host)
        modules.forEach { it.onSimulate(turn) }
        assertNull(checkNotNull(MockBukkit.getMock()).servicesManager.load(MAnimals::class.java))
        assertEquals(3, calls.size)
        assertEquals(1, warnings.count { "failed turn" in it })
    }

    @Test
    fun `only an active provider receives body lifecycle callbacks`() {
        val animal =
            object : Animal {
                override val id = UUID(1, 2)
                override val species = NamespacedId.of("cat")
            }
        val observer =
            object : AnimalModule {
                override val id = NamespacedId.of("test", "observer")

                override fun onMaterialize(animal: Animal) {
                    calls += "bind ${animal.id}"
                }

                override fun onCheckpoint(animal: Animal) {
                    calls += "save ${animal.id}"
                }

                override fun onDematerialize(animal: Animal) {
                    calls += "unbind ${animal.id}"
                }

                override fun onRetire(animal: Animal) {
                    calls += "retire ${animal.id}"
                }
            }
        val plugin = addon("Observer") { it.register(observer) }
        manager.enablePlugin(host)
        val module = checkNotNull(host.core.modules.get(observer.id))

        fun cycle() {
            module.onMaterialize(animal)
            module.onCheckpoint(animal)
            module.onDematerialize(animal)
            module.onRetire(animal)
        }
        cycle()
        assertTrue(calls.isEmpty())
        manager.enablePlugin(plugin)
        cycle()
        val expected = listOf("bind", "save", "unbind", "retire").map { "$it ${animal.id}" }
        assertEquals(expected, calls)
        manager.disablePlugin(plugin)
        cycle()
        assertEquals(expected, calls)
    }

    @Test
    fun `doctor lists a failed module as registered without claiming it is active`() {
        val bad = addon("Bad") { it.register(module("bad")) }
        manager.enablePlugin(host)
        manager.enablePlugin(bad)
        val report = commands(host.core, server).handle(server.consoleSender, "doctor")
        assertTrue(report.any { it.startsWith("registered modules:") && "test:bad" in it }, report.toString())
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `shutdown persists live progress and checkpoints only an enabled provider`(providerFirst: Boolean) {
        var steps = 0
        val provider =
            addon("Progress") {
                it.register(
                    object : AnimalModule {
                        override val id = Progress.id

                        override fun onCheckpoint(animal: Animal) {
                            calls += "checkpoint"
                            check(host.core.control().writeData(animal, Progress, steps))
                        }

                        override fun onDematerialize(animal: Animal) {
                            calls += "unbind"
                        }

                        override fun onDisable() {
                            calls += "disable"
                        }
                    },
                )
            }
        val file = host.dataFolder.resolve("species/probe.yml")
        file.parentFile.mkdirs()
        file.writeText("body: {type: CAT, movement: ground}")
        manager.enablePlugin(host)
        manager.enablePlugin(provider)
        val world = FarmWorld(server).also(server::addWorld)
        val animal = checkNotNull(host.core.spawner().spawn(NamespacedId.of("probe"), world.spawnLocation))
        val body = checkNotNull(host.core.control().body(animal))
        calls.clear()
        steps = 7
        if (providerFirst) {
            assertTrue(host.core.control().writeData(animal, Progress, steps))
            manager.disablePlugin(provider)
        }
        manager.disablePlugin(host)
        val saved = checkNotNull(IndividualCodec().read(body.persistentDataContainer))
        assertEquals(7, saved.read(Progress))
        assertEquals(if (providerFirst) listOf("disable") else listOf("checkpoint", "unbind", "disable"), calls)
    }

    @Test
    fun `the dependent waits for its provider even when its plugin enables first`() {
        val child = addon("Child") { it.register(module("child", "parent")) }
        val parent = addon("Parent") { it.register(module("parent")) }
        manager.enablePlugin(host)
        manager.enablePlugin(child)
        assertTrue(calls.isEmpty())
        manager.enablePlugin(parent)
        assertEquals(listOf("enable parent", "enable child"), calls)
        manager.disablePlugin(host)
        assertEquals(listOf("disable child", "disable parent"), calls.takeLast(2))
    }

    @Test
    fun `only healthy modules run and provider shutdown stops dependents once`() {
        val child = addon("Child") { it.register(module("child", "parent")) }
        val parent = addon("Parent") { it.register(module("parent")) }
        val bad = addon("Bad") { it.register(module("bad")) }
        manager.enablePlugin(host)
        assertNotNull(host.core.modules.get(NamespacedId.of("test", "child")))
        manager.enablePlugin(parent)
        manager.enablePlugin(bad)
        manager.enablePlugin(child)
        assertTrue(!host.core.reload().failed)
        manager.disablePlugin(parent)
        manager.disablePlugin(child)
        manager.disablePlugin(host)
        assertEquals(
            listOf(
                "enable parent",
                "enable bad",
                "disable bad",
                "enable child",
                "reload parent",
                "reload child",
                "disable child",
                "disable parent",
            ),
            calls,
        )
    }
}
