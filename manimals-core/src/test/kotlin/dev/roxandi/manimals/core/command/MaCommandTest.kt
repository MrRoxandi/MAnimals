@file:Suppress("MaxLineLength")

package dev.roxandi.manimals.core.command

import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledBreed
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.Lod
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.content.CoreSnapshot
import dev.roxandi.manimals.core.content.LoadReport
import dev.roxandi.manimals.core.simulation.BudgetSettings
import dev.roxandi.manimals.core.simulation.LodStatus
import dev.roxandi.manimals.engine.behavior.BehaviorEvent
import dev.roxandi.manimals.engine.config.Diagnostic
import dev.roxandi.manimals.engine.config.DiagnosticCode
import dev.roxandi.manimals.engine.config.SourcePos
import dev.roxandi.manimals.testkit.GoldenFile
import org.bukkit.Location
import org.bukkit.command.CommandSender
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.UUID

internal val HORSE = NamespacedId.of("horse")

internal fun sampleSpecies(): CompiledSpecies =
    CompiledSpecies(
        id = HORSE,
        name = "Horse",
        body = BodySpec.Vanilla(EntityType.HORSE),
        movement = MovementClass.GROUND,
        stages = emptyList(),
        modules = emptyList(),
        animations = emptyMap(),
        animationFallback = emptyMap(),
        tags = emptySet(),
        genes =
            mapOf(
                "speed" to GeneSpec.Range(0.18, 0.34, 0.0, false),
                "lifespan" to GeneSpec.Range(1_728_000.0, 3_456_000.0, 0.0, true),
                "color" to GeneSpec.Alleles(listOf("W", "B")),
            ),
        personality = emptyMap(),
        breeds = mapOf("arab" to CompiledBreed("arab", null, emptyMap())),
        cosmeticSlots = emptyMap(),
        maxAttached = null,
        removedGoals = emptySet(),
    )

internal class FakeActions(
    private val species: List<CompiledSpecies> = listOf(sampleSpecies()),
) : MaActions {
    var spawned: Triple<NamespacedId, Map<String, Double>, Location>? = null
    var source: String? = null
    var event: BehaviorEvent? = null
    var traced: Pair<Entity, Boolean>? = null
    var set: Triple<Entity, String, String>? = null
    var scale: Double = 1.0
    var tag: Boolean = false

    override fun reload(): LoadReport = LoadReport(emptyList(), CoreSnapshot(7, emptyMap(), emptyList()))

    override fun validate(): LoadReport = LoadReport(emptyList(), null, candidates = species().associateBy { it.id })

    override fun revision(): Long = 7

    override fun species(): Collection<CompiledSpecies> = species

    override fun speciesOf(entity: Entity): CompiledSpecies? = species.firstOrNull()

    override fun spawn(
        species: NamespacedId,
        breed: String?,
        genes: Map<String, Double>,
        profile: String,
        at: Location,
        sender: CommandSender,
    ): List<String> {
        spawned = Triple(species, genes, at)
        return listOf("MAnimals: spawned")
    }

    override fun inspect(
        entity: Entity,
        source: String?,
        sender: CommandSender,
    ): List<String> {
        this.source = source
        return listOf("MAnimals: animal ${entity.uniqueId}")
    }

    override fun behaviorGraph(species: NamespacedId): String? = "stateDiagram-v2\n"

    override fun behaviorTrace(
        entity: Entity,
        on: Boolean,
    ): Boolean {
        traced = entity to on
        return true
    }

    override fun behaviorSet(
        entity: Entity,
        region: String,
        state: String,
    ): Boolean {
        set = Triple(entity, region, state)
        return true
    }

    override fun behaviorEmit(
        entity: Entity,
        event: BehaviorEvent,
    ): Boolean {
        this.event = event
        return true
    }

    override fun timeScale(
        value: Double?,
        sender: CommandSender,
    ): List<String> {
        if (value != null) scale = value
        return listOf("MAnimals: time scale $scale")
    }

    var lodStatus = LodStatus(emptyMap(), 0, 0.0, BudgetSettings())

    override fun lod(): LodStatus = lodStatus

    override fun debugTag(entity: Entity): Boolean {
        tag = !tag
        return tag
    }
}

class MaCommandTest {
    private lateinit var server: ServerMock
    private lateinit var actions: FakeActions
    private lateinit var command: MaCommand

    @BeforeEach
    fun setUp() {
        server = MockBukkit.mock()
        actions = FakeActions()
        command = MaCommand(actions, server)
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    @Test
    fun `cosmetic tuning reports invalid arguments and disk errors separately`() {
        val sender = server.consoleSender
        val ma =
            MaCommand(
                object : MaActions by FakeActions() {
                    override fun tune(args: List<String>): Boolean {
                        if (args.lastOrNull() == "fail") throw java.io.IOException()
                        return args.firstOrNull() == "tune"
                    }
                },
                server,
            )
        assertEquals(listOf("tune"), ma.suggest(sender, listOf("cosmetic", "t")))
        assertTrue(ma.suggest(sender, listOf("cosmetic", "x")).isEmpty())
        val usage = ma.handle(sender, listOf("cosmetic"))
        val ok = ma.handle(sender, listOf("cosmetic", "tune", "cap", "horse", "0", "1", "0", "1"))
        val failure = ma.handle(sender, listOf("cosmetic", "tune", "fail"))
        assertEquals(3, setOf(ok, usage, failure).size)
    }

    @Test
    fun `no subcommand shows the usage`() {
        val lines = command.handle(server.consoleSender, emptyList())
        assertTrue(lines.any { "doctor" in it && "--profile" in it })
        assertTrue(lines.any { "population" in it && "preview" in it })
        assertTrue(lines.first().contains("reload|validate|spawn"))
        assertEquals(lines, command.handle(server.consoleSender, listOf("help")))
        assertEquals(lines, command.handle(server.consoleSender, listOf("wat")))
    }

    @Test
    fun `a reload shows the revision and every warning`() {
        val warning =
            Diagnostic(DiagnosticCode.UNKNOWN_KEY, "unknown key", SourcePos("species/horse.yml", 3, 5))
        val lines =
            MaCommand(
                object : MaActions by actions {
                    override fun reload() = LoadReport(listOf(warning), CoreSnapshot(7, emptyMap(), emptyList()))
                },
                server,
            ).handle(server.consoleSender, listOf("reload"))
        assertTrue("content revision 7 published" in lines.first(), lines.first())
        assertTrue(lines.any { "warning QL-CFG-020" in it }, lines.toString())
    }

    @Test
    fun `a failed reload says the old revision stays`() {
        val error = Diagnostic(DiagnosticCode.WRONG_VALUE, "bad value", SourcePos("species/horse.yml", 1, 1))
        val lines =
            MaCommand(
                object : MaActions by actions {
                    override fun reload() = LoadReport(listOf(error), null)
                },
                server,
            ).handle(server.consoleSender, listOf("reload"))
        assertTrue("not reloaded; revision 7 stays" in lines.first(), lines.first())
        assertTrue(lines.any { "error QL-CFG-021" in it }, lines.toString())
    }

    @Test
    fun `validate reports without publishing and names the species`() {
        val lines = command.handle(server.consoleSender, listOf("validate", "horse"))
        assertTrue("content is valid" in lines.first(), lines.first())
        assertTrue(lines.any { "species manimals:horse is compiled" in it }, lines.toString())
    }

    @Test
    @Tag("R-SPC-01")
    fun `spawn parses the breed, the gene values and the place`() {
        val world = server.addSimpleWorld("world")
        val lines =
            command.handle(
                server.consoleSender,
                listOf("spawn", "horse", "arab", "speed=0.3", "--at", "world,0,5,0"),
            )
        assertEquals(listOf("MAnimals: spawned"), lines)
        assertEquals(HORSE, actions.spawned?.first)
        assertEquals(mapOf("speed" to 0.3), actions.spawned?.second)
        assertEquals(Location(world, 0.0, 5.0, 0.0), actions.spawned?.third)
    }

    @Test
    fun `spawn refuses an unknown gene and a value outside the species`() {
        server.addSimpleWorld("world")
        assertTrue(
            command
                .handle(server.consoleSender, listOf("spawn", "horse", "nope=1", "--at", "world,0,5,0"))
                .first()
                .contains("has no gene nope"),
        )
        assertTrue(
            command
                .handle(server.consoleSender, listOf("spawn", "horse", "speed=9", "--at", "world,0,5,0"))
                .first()
                .contains("from 0.18"),
        )
    }

    @Test
    fun `inspect takes the entity and the source path`() {
        val player = server.addPlayer()
        val lines =
            command.handle(
                server.consoleSender,
                listOf("inspect", player.uniqueId.toString(), "--source", "genes.speed"),
            )
        assertEquals(listOf("MAnimals: animal ${player.uniqueId}"), lines)
        assertEquals("genes.speed", actions.source)
    }

    @Test
    fun `behavior graph, trace, set and emit reach the animal`() {
        val player = server.addPlayer()
        val id = player.uniqueId.toString()
        assertEquals(
            "stateDiagram-v2",
            command.handle(server.consoleSender, listOf("behavior", "graph", "horse")).last(),
        )
        command.handle(server.consoleSender, listOf("behavior", "trace", "on", id))
        assertEquals(player to true, actions.traced)
        command.handle(server.consoleSender, listOf("behavior", "set", "activity", "idle", id))
        assertEquals("idle", actions.set?.third)
        command.handle(server.consoleSender, listOf("behavior", "emit", "damaged", "by=player", id))
        assertEquals(BehaviorEvent("damaged", mapOf("by" to "player")), actions.event)
    }

    @Test
    fun `time sets and reads the multiplier`() {
        assertEquals("MAnimals: time scale 2.0", command.handle(server.consoleSender, listOf("time", "2")).first())
        assertEquals(2.0, actions.scale)
        command.handle(server.consoleSender, listOf("time", "101"))
        assertEquals(2.0, actions.scale)
    }

    @Test
    fun `debug lod shows the animals by level and the budget of the last tick`() {
        actions.lodStatus = LodStatus(mapOf(Lod.FULL to 2, Lod.SLEEPING to 5), 3, 0.5, BudgetSettings())
        val lines = command.handle(server.consoleSender, listOf("debug", "lod"))
        assertEquals("MAnimals: LOD full 2, simple 0, sleeping 5", lines[0])
        assertEquals("MAnimals: last tick served 3 animals in 0.50 ms of 4.0 ms; up to 64 animals a tick", lines[1])
    }

    @Test
    fun `debug tag toggles`() {
        val player = server.addPlayer()
        assertTrue(
            command
                .handle(
                    server.consoleSender,
                    listOf("debug", "tag", player.uniqueId.toString()),
                ).first()
                .contains("on"),
        )
    }

    @Test
    fun `a sender without the permission is refused`() {
        val player = server.addPlayer()
        val commands =
            listOf(
                listOf("reload"),
                listOf("validate"),
                listOf("spawn", "horse"),
                listOf("inspect", player.uniqueId.toString()),
                listOf("debug", "lod"),
                listOf("behavior", "graph", "horse"),
                listOf("time", "1"),
            )
        commands.forEach { args ->
            val lines = command.handle(player, args)
            assertTrue(lines.first().contains("you need manimals.admin"), args.toString())
        }
    }

    @Test
    fun `a subcommand grant only suggests arguments for that command`() {
        val player = server.addPlayer()
        player.addAttachment(MockBukkit.createMockPlugin(), "manimals.admin.debug", true)
        assertEquals(listOf("lod", "tag"), command.suggest(player, listOf("debug", "")))
        assertTrue(command.suggest(player, listOf("behavior", "")).isEmpty())
    }

    @Test
    fun `suggestions follow the typed subcommand`() {
        val player = server.consoleSender
        assertEquals(listOf("reload"), command.suggest(player, listOf("re")))
        assertEquals(listOf("manimals:horse"), command.suggest(player, listOf("spawn", "manimals:h")))
        assertEquals(listOf("manimals:horse"), command.suggest(player, listOf("spawn", "ho")))
        assertEquals(listOf("graph", "trace", "set", "emit"), command.suggest(player, listOf("behavior", "")))
    }

    @Test
    fun `a trailing space starts a new argument and keeps the typed line`() {
        assertEquals(listOf("spawn", ""), split("spawn "))
        assertEquals(listOf("behavior", "set", ""), split("behavior set "))
        assertEquals(listOf("debug", ""), split("debug "))
        assertTrue(command.suggest(server.consoleSender, split("behavior set ")).isEmpty())
    }

    @Test
    fun `the inspect output is recorded`() {
        val view =
            InspectView(
                id = UUID.fromString("00000000-0000-0001-0000-000000000002"),
                species = HORSE,
                speciesName = "Horse",
                breed = "arab",
                seed = 42,
                loadedTicks = 500,
                seenAt = 900,
                genes =
                    mapOf(
                        "speed" to Gene.Number(0.3),
                    ),
                personality = mapOf("bravery" to 0.4),
                emotions = mapOf("fear" to 0.25),
                emotionsAt = 1_000,
                behavior =
                    dev.roxandi.manimals.engine.behavior.BehaviorSnapshot(
                        "grazer",
                        mapOf(
                            "activity" to
                                listOf(
                                    dev.roxandi.manimals.engine.behavior
                                        .NodeSnapshot("activity/idle", 5),
                                ),
                        ),
                        history = mapOf("activity/rest" to "activity/rest/chew"),
                        vars =
                            mapOf(
                                "count" to
                                    dev.roxandi.manimals.engine.behavior
                                        .VarSnapshot(3),
                            ),
                        conditions = setOf("activity/idle#t0"),
                    ),
                choose = mapOf("activity/approach" to 0.8),
                needs = mapOf(NamespacedId.of("hunger") to 87.5),
                weight = 0.9,
                traits = setOf("fast"),
            )
        GoldenFile.assertMatches("inspect.txt", InspectFormat.lines(view).joinToString("\n", postfix = "\n"))
    }
}
