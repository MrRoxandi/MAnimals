@file:Suppress("MaxLineLength")

package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.BodyWorld
import dev.roxandi.manimals.core.behavior.RecordedEffects
import dev.roxandi.manimals.core.behavior.ThreadsOfTest
import dev.roxandi.manimals.testkit.SeededRandom
import org.bukkit.Location
import org.bukkit.command.CommandSender
import org.bukkit.entity.Horse
import org.bukkit.entity.TextDisplay
import org.incendo.cloud.CommandManager
import org.incendo.cloud.execution.ExecutionCoordinator
import org.incendo.cloud.internal.CommandRegistrationHandler
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.plugin.PluginMock
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

private val SPECIES =
    """
    body: { type: HORSE, movement: ground }
    genes:
      speed: { min: 0.18, max: 0.34 }
    behavior:
      regions:
        activity:
          initial: idle
          states:
            idle: { after: 1h -> idle }
            walk: { after: 1h -> idle }
          transitions:
            - on: petted -> walk
    """.trimIndent()

class MaCommandCoreTest {
    @Test
    fun `diagnostics distinguish live policy providers and pending switches without publishing`() {
        val commands = MaCommands(core, server)
        val sender = server.consoleSender
        val player = server.addPlayer()
        val horse = spawn()
        val id = checkNotNull(core.animals().get(horse)).id
        val revision = core.revision
        root
            .resolve("modules")
            .createDirectories()
            .resolve("behavior.yaml")
            .writeText("enabled: false")
        root
            .resolve("profiles")
            .createDirectories()
            .resolve("field.yml")
            .writeText("capabilities: {behavior: true}")
        for (line in listOf("doctor", "profile inspect $id", "population list", "explain $id", "validate --profile")) {
            assertTrue(commands.handle(player, line).single().contains("manimals.admin.${line.substringBefore(' ')}"))
        }
        val doctor = commands.handle(sender, "doctor").joinToString()
        assertTrue("owners_index" in doctor && "BACKEND_UNAVAILABLE" in doctor && "minecraft" in doctor, doctor)
        assertTrue("pack_id" in doctor && "protection" in doctor, doctor)
        val pending = commands.handle(sender, "validate --profile field").joinToString()
        assertTrue("profile field: behavior" in pending && "profiles/field.yml:" in pending, pending)
        assertTrue("behavior" in pending && "restart" in pending && "configured=false" in pending, pending)
        assertTrue("unknown profile" in commands.handle(sender, "validate --profile absent").joinToString())
        assertTrue(commands.suggest(sender, "validate --p").contains("--profile"))
        assertTrue(commands.suggest(sender, "validate --profile le").contains("legacy"))
        val profile = commands.handle(sender, "profile inspect $id").joinToString()
        assertTrue("legacy" in profile && "behavior" in profile && "$id" in profile, profile)
        val explain = commands.handle(sender, "explain ${horse.uniqueId}").joinToString()
        assertTrue("VANILLA" in explain && "owners_index" in explain && "horse.yml:" in explain, explain)
        assertEquals(revision, core.revision)
        assertFalse("field" in checkNotNull(core.snapshot()).profiles)
    }

    @Test
    fun `profile coverage ignores empty command reactions but keeps transitions and nonempty reactions`() {
        val behavior =
            SPECIES.replace("petted -> walk", "command{name=follow} -> walk") +
                "\n  triggers: [{on: command, do: []}, {on: 'command{name=sit}', do: [stop]}]"
        root.resolve("species/horse.yml").writeText(behavior)
        val lines = MaCommands(core, server).handle(server.consoleSender, "validate --profile legacy")
        val coverage = lines.single { "manimals:horse" in it && "command handlers=" in it }
        assertTrue("handlers=[follow, sit] unhandled=[stay, home, guard]" in coverage, coverage)
    }

    @Test
    fun `reserved words warn at legacy sources but reject a strict pack and retain the revision`() {
        val text = SPECIES.replace("- on: petted -> walk", "- { on: birth, do: [ 'damage @rider' ], to: walk }")
        val file = root.resolve("species/horse.yml")
        file.writeText(text)
        val legacy = core.reload()
        assertFalse(legacy.failed, legacy.diagnostics.toString())
        val warnings = legacy.diagnostics.filter { "reserved" in it.message }
        assertEquals(3, warnings.size, legacy.diagnostics.toString())
        assertTrue(warnings.all { it.pos.file == "species/horse.yml" && it.pos.line > 1 })
        val pack = root.resolve("packs/check").createDirectories()
        val manifest = pack.resolve("pack.yml")
        manifest.writeText("id: check\nversion: 1")
        pack
            .resolve("species")
            .createDirectories()
            .resolve("test.yml")
            .writeText(text)
        assertFalse(core.reload().failed)
        val revision = core.revision
        manifest.writeText("id: check\nversion: 1\nstrict: true")
        val strict = core.validate()
        assertTrue(strict.failed, strict.diagnostics.toString())
        assertEquals(3, strict.diagnostics.count { "reserved" in it.message && it.pos.file.startsWith("packs/check/") })
        assertTrue(core.reload().failed)
        assertEquals(revision, core.revision)
    }

    @Test
    fun `author commands validate the pending files without publishing or bypassing permissions`() {
        val commands = MaCommands(core, server)
        val sender = server.consoleSender
        val player = server.addPlayer()
        val revision = core.revision
        root
            .resolve("templates")
            .createDirectories()
            .resolve("herd.yml")
            .writeText("abstract: true")
        core.reload()
        commands.handle(player, "schema export")
        assertFalse(root.resolve(".schema").exists())
        commands.handle(sender, "schema export")
        assertTrue("movement" in root.resolve(".schema/species.json").readText())
        commands.handle(sender, "docs export")
        assertTrue(root.resolve("docs/dsl.md").exists())
        commands.handle(sender, "new species ox --from herd")
        assertTrue(root.resolve("species/ox.yml").exists())
        assertFalse(core.validate().failed)
        assertTrue(commands.handle(sender, "preview").any { "manimals:ox" in it })
        assertEquals(revision + 1, core.revision)
        assertEquals(null, core.species().get(NamespacedId.of("ox")))
        commands.handle(sender, "lang extract")
        assertTrue("species.ox.name" in root.resolve("lang/en.yml").readText())
        assertTrue(commands.handle(sender, "new species ../bad --from herd").first().contains("MAnimals"))
        assertTrue(commands.handle(sender, "docs wrong").first().contains("/ma"))
    }

    @Test
    fun `Cloud dispatches literals and completes only the remaining arguments`() {
        val manager =
            object : CommandManager<CommandSender>(
                ExecutionCoordinator.simpleCoordinator(),
                CommandRegistrationHandler.nullCommandRegistrationHandler(),
            ) {
                override fun hasPermission(
                    sender: CommandSender,
                    permission: String,
                ) = sender.hasPermission(permission)
            }
        val commands = MaCommands(core, server)
        registerRoutes(manager, { commands }) { it }
        val sender = server.consoleSender
        val executor = manager.commandExecutor()
        executor.executeCommand(sender, "ma time 2").join()
        executor.executeCommand(sender, "ma schema export").join()
        assertTrue(root.resolve(".schema/species.json").exists())
        val schema = root.resolve(".schema/profiles.json").readText()
        assertTrue(listOf("command-trust", "pet", "play").all { "\"$it\"" in schema })
        for (line in listOf("doctor", "validate --profile legacy", "population list")) {
            executor.executeCommand(sender, "ma $line").join()
        }
        executor.executeCommand(sender, "ma time").join()
        assertEquals(2.0, core.timeScale)
        val suggestions = manager.suggestionFactory().suggestImmediately(sender, "ma debug ").list()
        assertEquals(setOf("lod", "tag"), suggestions.map { it.suggestion() }.toSet())
        val profiles = manager.suggestionFactory().suggestImmediately(sender, "ma validate --profile le").list()
        assertTrue(profiles.any { it.suggestion().endsWith("legacy") }, profiles.toString())
        val horse = spawn()
        executor.executeCommand(sender, "ma profile inspect ${horse.uniqueId}").join()
        executor.executeCommand(sender, "ma explain ${horse.uniqueId}").join()
        val inspector = server.addPlayer()
        inspector.addAttachment(plugin, "manimals.admin.inspect", true)
        executor.executeCommand(inspector, "ma inspect ${horse.uniqueId} --source genes.speed").join()
        val lines = generateSequence { inspector.nextMessage() }.toList()
        assertTrue(lines.any { "source genes.speed" in it && "horse.yml" in it }, lines.toString())
        val player = server.addPlayer()
        val factory = manager.suggestionFactory()
        assertTrue(factory.suggestImmediately(player, "ma validate --profile le").list().isEmpty())
        assertTrue(factory.suggestImmediately(player, "ma population ").list().isEmpty())
        player.addAttachment(plugin, "manimals.admin.doctor", true)
        executor.executeCommand(player, "ma doctor").join()
        assertTrue(generateSequence { player.nextMessage() }.any { "owners_index" in it })
        assertTrue(factory.suggestImmediately(player, "ma spawn ho").list().isEmpty())
        player.addAttachment(plugin, "manimals.admin.spawn", true)
        val matches = factory.suggestImmediately(player, "ma spawn ho").list()
        assertEquals(listOf("manimals:horse"), matches.map { it.suggestion() })
        val graph = factory.suggestImmediately(sender, "ma behavior graph ho").list()
        assertEquals(listOf("manimals:horse"), graph.map { it.suggestion() })
        runCatching { executor.executeCommand(player, "ma time 5").join() }
        assertEquals(2.0, core.timeScale)
    }

    @TempDir
    lateinit var root: Path

    private lateinit var server: ServerMock
    private lateinit var plugin: PluginMock
    private lateinit var world: BodyWorld
    private lateinit var core: MAnimalsCore
    private lateinit var command: MaCommand
    private val logs = mutableListOf<String>()

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
        plugin = MockBukkit.createMockPlugin("MAnimals")
        world = BodyWorld(server).also(server::addWorld)
        root.resolve("species").createDirectories()
        root.resolve("species/horse.yml").writeText(SPECIES)
        core =
            MAnimalsCore(plugin, root, SeededRandom(1), { _, _ -> }, effects = RecordedEffects(ThreadsOfTest())) {
                logs +=
                    it
            }
        core.onLoad(emptyList())
        core.onEnable()
        command = MaCommand(CoreMaActions(core), server)
    }

    @AfterEach
    fun tearDown() {
        core.onDisable()
        MockBukkit.unmock()
    }

    private fun spawn(): Horse {
        val lines =
            command.handle(
                server.consoleSender,
                listOf("spawn", "horse", "--at", "${world.name},0,5,0", "speed=0.3"),
            )
        assertTrue(lines.first().startsWith("MAnimals: spawned"), lines.toString())
        return world.entities
            .filterIsInstance<Horse>()
            .single()
            .also { core.animals().get(it) }
    }

    @Test
    fun `spawn writes the gene it is given`() {
        val body = spawn()
        val animal = checkNotNull(core.animals().get(body) as? dev.roxandi.manimals.core.animal.Individual)
        assertEquals("legacy", animal.profile.id)
        assertEquals(0.3, (animal.genes["speed"] as Gene.Number).value, 1e-9)
    }

    @Test
    fun `spawn selects a loaded profile alongside a breed and console location`() {
        val profiles = root.resolve("profiles").createDirectories()
        profiles.resolve("field.yml").writeText("capabilities: {behavior: true}")
        root.resolve("species/horse.yml").writeText("$SPECIES\nbreeds: {arab: {name: Arab}}")
        assertFalse(core.reload().failed)
        val commands = MaCommands(core, server)
        val line = "spawn horse arab --profile field --at ${world.name},2,5,3"
        assertTrue("manimals.admin.spawn" in commands.handle(server.addPlayer(), line).single())
        val reply = commands.handle(server.consoleSender, line).single()
        assertTrue("spawned" in reply, reply)
        val body = world.entities.filterIsInstance<Horse>().single()
        assertEquals(Location(world, 2.0, 5.0, 3.0), body.location)
        val animal = checkNotNull(core.animals().get(body))
        assertEquals("field", animal.profile.id)
        assertEquals("arab", animal.breed)
    }

    @Test
    fun `scheduled spawn preserves its profile and rejects removal before the region tick`() {
        val file = root.resolve("profiles").createDirectories().resolve("field.yml")
        file.writeText("capabilities: {behavior: true}")
        assertFalse(core.reload().failed)
        val actions = CoreMaActions(core)
        val at = Location(world, 2.0, 5.0, 3.0)
        val sender = server.consoleSender
        val scheduler = checkNotNull(MockBukkit.getMock()).scheduler

        fun schedule() {
            val reply =
                CompletableFuture.supplyAsync {
                    actions.spawn(NamespacedId.of("horse"), null, emptyMap(), "field", at, sender)
                }
            assertTrue("scheduled" in reply.get(5, TimeUnit.SECONDS).single())
        }

        schedule()
        assertTrue(world.entities.none { it is Horse })
        scheduler.performOneTick()
        val horse = world.entities.filterIsInstance<Horse>().single()
        assertEquals("field", checkNotNull(core.animals().get(horse)).profile.id)
        schedule()
        file.deleteExisting()
        assertFalse(core.reload().failed)
        scheduler.performOneTick()
        assertEquals(listOf(horse), world.entities.filterIsInstance<Horse>())
    }

    @Test
    fun `missing duplicate and unknown spawn profiles never fall back to legacy`() {
        val commands = MaCommands(core, server)
        val at = "--at ${world.name},2,5,3"
        val invalid =
            listOf(
                "$at --profile",
                "--profile $at legacy",
                "--profile legacy $at --profile legacy",
                "$at --profile absent",
                "$at --profile bad:id!",
            )
        for (args in invalid) {
            val reply = commands.handle(server.consoleSender, "spawn horse $args").single()
            assertTrue("--profile" in reply, reply)
            assertTrue(world.entities.none { it is Horse }, args)
        }
    }

    @Test
    fun `inspect shows the behavior and the source of a value`() {
        val body = spawn()
        val lines =
            command.handle(
                server.consoleSender,
                listOf("inspect", body.uniqueId.toString(), "--source", "genes.speed"),
            )
        assertTrue(lines.any { "gene speed: 0.3" in it }, lines.toString())
        assertTrue(lines.any { "species/horse.yml" in it && "source genes.speed" in it }, lines.toString())
    }

    @Test
    fun `behavior graph and emit reach the live animal`() {
        val body = spawn()
        val graph = command.handle(server.consoleSender, listOf("behavior", "graph", "horse"))
        assertTrue(graph.any { "stateDiagram-v2" in it }, graph.toString())

        val emitted =
            command.handle(server.consoleSender, listOf("behavior", "emit", "petted", body.uniqueId.toString()))
        assertTrue(emitted.first().contains("event petted"), emitted.toString())
        assertTrue(core.brainOf(body) != null)
    }

    @Test
    fun `behavior trace and set reach the brain and report a missing state`() {
        val body = spawn()
        val id = body.uniqueId.toString()
        assertTrue(
            command.handle(server.consoleSender, listOf("behavior", "trace", "on", id)).first().contains("trace on"),
        )
        assertTrue(core.brainOf(body)?.trace == true)
        assertTrue(
            command
                .handle(
                    server.consoleSender,
                    listOf("behavior", "set", "activity", "walk", id),
                ).first()
                .contains("goes to walk"),
        )
        assertTrue(
            command
                .handle(
                    server.consoleSender,
                    listOf("behavior", "set", "activity", "nope", id),
                ).first()
                .contains("no state"),
        )
        assertTrue(
            command.handle(server.consoleSender, listOf("behavior", "trace", "off", id)).first().contains("trace off"),
        )
    }

    @Test
    fun `a species without a behavior and a spawn that cannot work are reported`() {
        root.resolve("species/sheep.yml").writeText("body: { type: SHEEP, movement: ground }")
        core.reload()
        assertTrue(
            command.handle(server.consoleSender, listOf("behavior", "graph", "sheep")).first().contains("no behavior"),
        )
        assertTrue(
            command
                .handle(
                    server.consoleSender,
                    listOf("spawn", "horse", "arab", "--at", "${world.name},0,5,0"),
                ).first()
                .contains("cannot spawn"),
        )
    }

    @Test
    fun `source names the missing path and a value inside a scalar`() {
        val body = spawn()
        val id = body.uniqueId.toString()
        assertTrue(
            command
                .handle(server.consoleSender, listOf("inspect", id, "--source", "genes.nope"))
                .any { "there is no nope" in it },
        )
        assertTrue(
            command
                .handle(server.consoleSender, listOf("inspect", id, "--source", "genes.speed.min.value"))
                .any { "inside a value" in it },
        )
    }

    @Test
    fun `a vanilla entity has no animal and no behavior`() {
        val body = spawn()
        val vanilla = world.spawn(Location(world, 0.0, 5.0, 0.0), org.bukkit.entity.Horse::class.java)
        val id = vanilla.uniqueId.toString()
        assertTrue(command.handle(server.consoleSender, listOf("inspect", id)).first().contains("is not an animal"))
        assertTrue(
            command
                .handle(
                    server.consoleSender,
                    listOf("behavior", "trace", "on", id),
                ).first()
                .contains("has no behavior"),
        )
        assertTrue(
            command
                .handle(
                    server.consoleSender,
                    listOf("behavior", "emit", "petted", id),
                ).first()
                .contains("has no behavior"),
        )
        assertEquals(null, CoreMaActions(core).speciesOf(vanilla))
        assertEquals(NamespacedId.of("horse"), CoreMaActions(core).speciesOf(body)?.id)
        send(MaCommands(core, server), server.consoleSender, listOf("time", "1"))
    }

    @Test
    fun `time is read and set from the console`() {
        assertEquals("MAnimals: time scale 2.0", command.handle(server.consoleSender, listOf("time", "2")).first())
        assertEquals(2.0, core.timeScale)
    }

    @Test
    @Tag("R-SPC-05")
    fun `a player without the permission cannot spawn`() {
        val player = server.addPlayer()
        val lines = command.handle(player, listOf("spawn", "horse"))
        assertTrue(lines.first().contains("you need manimals.admin"), lines.toString())
        assertTrue(world.entities.none { it is Horse })
    }
}
