@file:Suppress("MaxLineLength")

package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.content.CoreSnapshot
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.simulation.BudgetSettings
import dev.roxandi.manimals.core.simulation.LodStatus
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import org.bukkit.Location
import org.bukkit.command.CommandSender
import org.bukkit.entity.Entity
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.UUID

private class EdgeActions : MaActions {
    var spawned = false

    override fun reload(): LoadReport = LoadReport(emptyList(), CoreSnapshot(1, emptyMap(), emptyList()))

    override fun validate(): LoadReport = LoadReport(emptyList(), null)

    override fun revision(): Long = 1

    override fun species(): Collection<CompiledSpecies> = listOf(sampleSpecies())

    override fun speciesOf(entity: Entity) = sampleSpecies()

    override fun spawn(
        species: NamespacedId,
        breed: String?,
        genes: Map<String, Double>,
        profile: String,
        at: Location,
        sender: CommandSender,
    ): List<String> {
        spawned = true
        return listOf("MAnimals: spawned")
    }

    override fun inspect(
        entity: Entity,
        source: String?,
        sender: CommandSender,
    ) = listOf("MAnimals: inspected")

    override fun behaviorGraph(species: NamespacedId) = null

    override fun behaviorTrace(
        entity: Entity,
        on: Boolean,
    ) = false

    override fun behaviorSet(
        entity: Entity,
        region: String,
        state: String,
    ) = false

    override fun behaviorEmit(
        entity: Entity,
        event: BehaviorEvent,
    ) = false

    override fun timeScale(
        value: Double?,
        sender: CommandSender,
    ) = listOf("MAnimals: time scale 1.0")

    override fun debugTag(entity: Entity) = false

    override fun lod() = LodStatus(emptyMap(), 0, 0.0, BudgetSettings())
}

class MaCommandEdgeTest {
    private lateinit var server: ServerMock
    private lateinit var actions: EdgeActions
    private lateinit var command: MaCommand

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
        actions = EdgeActions()
        command = MaCommand(actions, server)
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun handle(vararg args: String) = command.handle(server.consoleSender, args.toList())

    @Test
    fun `bad or missing arguments are explained`() {
        server.addSimpleWorld("world")
        assertTrue(handle("spawn").first().contains("/ma spawn"))
        assertTrue(handle("spawn", "yeti").first().contains("there is no species"))
        assertTrue(handle("spawn", "horse", "not a breed").first().contains("from the console give --at"))
        assertTrue(handle("spawn", "horse", "--at", "nowhere").first().contains("--at needs world,x,y,z"))
        assertTrue(handle("spawn", "horse", "--at", "world,0,5,0", "speed=abc").first().contains("needs a number"))
        assertTrue(handle("spawn", "horse", "--at", "world,0,5,0", "color=W").first().contains("pair of alleles"))
        assertTrue(handle("spawn", "horse", "arab", "extra").first().contains("unexpected"))
        assertTrue(handle("validate", "Bad Id").any { "not a species id" in it })
        assertTrue(handle("inspect").first().contains("point at an animal"))
        assertTrue(handle("behavior").first().contains("behavior <trace|graph|set|emit>"))
        assertTrue(handle("behavior", "wat").first().contains("behavior <trace|graph|set|emit>"))
        assertTrue(handle("behavior", "trace", "maybe").first().contains("trace <on|off>"))
        assertTrue(handle("behavior", "set", "activity").first().contains("set <region> <state>"))
        assertTrue(handle("behavior", "emit").first().contains("emit <event>"))
        assertTrue(handle("debug").first().contains("debug <lod|tag>"))
        assertTrue(handle("debug", "tag").first().contains("point at an animal"))
        assertTrue(handle("time", "fast").first().contains("time scale"))
        assertFalse(actions.spawned)
    }

    @Test
    fun `extra arguments are usage errors`() {
        val player = server.addPlayer()
        val id = player.uniqueId.toString()
        assertTrue(handle("inspect", id, "extra").first().contains("/ma inspect"))
        assertTrue(handle("inspect", id, "--source").first().contains("/ma inspect"))
        assertTrue(handle("behavior", "trace", "on", id, "extra").first().contains("trace <on|off>"))
        assertTrue(handle("behavior", "set", "activity", "idle", id, "extra").first().contains("set <region> <state>"))
    }

    @Test
    fun `behavior commands report a missing behavior or state`() {
        val player = server.addPlayer()
        val id = player.uniqueId.toString()
        assertTrue(handle("behavior", "graph", "horse").first().contains("has no behavior"))
        assertTrue(handle("behavior", "trace", "off", id).first().contains("has no behavior"))
        assertTrue(handle("behavior", "set", "activity", "idle", id).first().contains("has no state"))
        assertTrue(handle("behavior", "emit", "petted", id).first().contains("has no behavior"))
    }

    @Test
    fun `a duration gene is read in its unit`() {
        server.addSimpleWorld("world")
        assertTrue(handle("spawn", "horse", "--at", "world,0,5,0", "lifespan=2d").first().contains("spawned"))
    }

    @Test
    fun `a place must be finite and inside the world border`() {
        server.addSimpleWorld("world")
        listOf("world,NaN,64,0", "world,Infinity,64,0", "world,1e9,64,0").forEach { at ->
            assertTrue(
                handle("spawn", "horse", "--at", at).first().contains("--at needs world,x,y,z"),
                at,
            )
        }
    }

    @Test
    fun `an entity id that is not an entity is not a target`() {
        assertTrue(handle("inspect", "not-a-uuid").first().contains("point at an animal"))
        assertTrue(handle("inspect", UUID.randomUUID().toString()).first().contains("point at an animal"))
    }

    @Test
    fun `source without a path is a usage error`() {
        val player = server.addPlayer()
        assertEquals(
            listOf("MAnimals: /ma inspect [entity] [--source <path>]"),
            command.handle(server.consoleSender, listOf("inspect", player.uniqueId.toString(), "--source")),
        )
    }

    @Test
    fun `a subcommand permission is enough`() {
        val plugin = MockBukkit.createMockPlugin("MAnimals")
        val player = server.addPlayer()
        player.addAttachment(plugin, "manimals.admin.spawn", true)
        assertTrue(command.handle(player, listOf("spawn", "horse")).first().contains("spawned"))
        assertTrue(actions.spawned)
    }

    @Test
    fun `splitting keeps a quoted piece together`() {
        assertEquals(listOf("spawn", "horse", "speed=0.3"), split("spawn horse speed=0.3"))
        assertEquals(listOf("inspect", "a b"), split("inspect \"a b\""))
        assertEquals(emptyList<String>(), split("   "))
    }

    @Test
    fun `the cloud sender says when the core is not ready`() {
        send(null, server.consoleSender, listOf("reload"))
    }

    @Test
    fun `an animal without much data prints the empty parts`() {
        val view =
            InspectView(
                UUID.fromString("00000000-0000-0001-0000-000000000002"),
                NamespacedId.of("horse"),
                null,
                null,
                1,
                2,
                null,
                emptyMap(),
                emptyMap(),
                emptyMap(),
                0,
                null,
                emptyMap(),
            )
        val lines = InspectFormat.lines(view)
        assertTrue(lines.any { "emotions: none" in it })
        assertTrue(lines.any { "behavior: none" in it })
        assertTrue(lines.any { "never saved" in it })
        assertNull(view.speciesName)
        assertEquals(listOf("manimals:horse 00000000-0000-0001-0000-000000000002"), InspectFormat.tag(view))
    }

    @Test
    fun `the tag prints the regions, emotions and scores`() {
        val view =
            InspectView(
                UUID.fromString("00000000-0000-0001-0000-000000000002"),
                NamespacedId.of("horse"),
                "Horse",
                "arab",
                1,
                2,
                3,
                mapOf("speed" to Gene.Number(0.3)),
                mapOf("bravery" to 0.4),
                mapOf("fear" to 0.256),
                0,
                null,
                mapOf("activity/approach" to 0.8),
            )
        val lines = InspectFormat.lines(view)
        assertTrue(lines.any { "gene speed: 0.3" in it })
        assertTrue(lines.any { "personality bravery: 0.4" in it })
        assertEquals(3, InspectFormat.tag(view).size)
        assertTrue(InspectFormat.tag(view).any { "fear 0.26" in it })
    }
}
