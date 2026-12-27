package dev.roxandi.manimals.core.animal

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalDematerialized
import dev.roxandi.manimals.api.AnimalLifecycle
import dev.roxandi.manimals.api.AnimalMaterialized
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.AnimalRetired
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSkin
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.GrowthSpec
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.RetirementResult
import dev.roxandi.manimals.api.SimulationTurn
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.StageAppearance
import dev.roxandi.manimals.api.StageSpec
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.core.simulation.LodSettings
import dev.roxandi.manimals.core.simulation.SimulationSettings
import dev.roxandi.manimals.testkit.FakeModelBackend
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.manimals.testkit.VirtualClock
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.attribute.Attribute
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Horse
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.entity.Pig
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.event.entity.EntityPortalEvent
import org.bukkit.event.entity.EntityTeleportEvent
import org.bukkit.event.entity.EntityTransformEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.world.EntitiesUnloadEvent
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.Locale
import java.util.UUID

private object Now : AnimalScheduler {
    override fun runOnEntity(
        entity: Entity,
        task: () -> Unit,
    ) = task()

    override fun runOnEntityLater(
        entity: Entity,
        delay: Long,
        task: () -> Unit,
    ) = task()

    override fun runAtRegion(
        location: Location,
        task: () -> Unit,
    ) = task()

    override fun runAsync(task: () -> Unit) = task()

    override fun runGlobal(task: () -> Unit) = task()

    override fun runGlobalRepeating(
        period: Long,
        task: () -> Unit,
    ) = Unit
}

private val HORSE = NamespacedId.of("horse")
private val DRAKE = NamespacedId.of("drake")
private val PANIC = NamespacedId.of("minecraft", "panic")

private fun species(
    id: NamespacedId,
    body: BodySpec,
    genes: Map<String, GeneSpec> = emptyMap(),
) = CompiledSpecies(
    id = id,
    name = null,
    body = body,
    movement = MovementClass.GROUND,
    stages = emptyList(),
    modules = emptyList(),
    animations = emptyMap(),
    animationFallback = emptyMap(),
    tags = emptySet(),
    genes = genes,
    personality = emptyMap(),
    breeds = emptyMap(),
    cosmeticSlots = emptyMap(),
    maxAttached = null,
    removedGoals = setOf(PANIC),
)

internal class TurnRecorder :
    AnimalModule,
    Listener {
    override val id = NamespacedId.of("test", "recorder")
    val turns = mutableListOf<SimulationTurn>()
    val hooks = mutableListOf<String>()
    val events = mutableListOf<String>()

    override fun onMaterialize(animal: Animal) {
        hooks += "bind"
    }

    override fun onDematerialize(animal: Animal) {
        hooks += "unbind"
    }

    override fun onRetire(animal: Animal) {
        hooks += "retire"
    }

    override fun onForget(animal: Animal) {
        hooks += "death"
    }

    @EventHandler
    fun bound(event: AnimalMaterialized) {
        events += "${event.id}:${event.cause}"
    }

    @EventHandler
    fun unbound(event: AnimalDematerialized) {
        events += "${event.id}:${event.cause}"
    }

    @EventHandler
    fun retired(event: AnimalRetired) {
        events += "${event.id}:${event.cause}"
    }

    @EventHandler
    fun died(event: EntityDeathEvent) {
        events += "death:${event.entity.uniqueId}"
    }

    override fun onSimulate(turn: SimulationTurn) {
        turns += turn
    }
}

private fun stage(
    name: String,
    model: String?,
    duration: Long? = null,
    scale: Double = 1.0,
) = StageSpec(name, model, null, scale, duration, null)

private fun catalog(content: Map<NamespacedId, CompiledSpecies>) =
    object : Species {
        override fun get(id: NamespacedId): CompiledSpecies? = content[id]

        override fun all(): Collection<CompiledSpecies> = content.values
    }

class DisabledMechanicsTest {
    @AfterEach
    fun stop() = MockBukkit.unmock()

    @Test
    fun `disabled mechanics leave saved animal data intact and stop turns and growth`() {
        val mock = MockBukkit.mock()
        val world = BodyWorld(mock).also(mock::addWorld)
        val horse =
            species(
                HORSE,
                BodySpec.Vanilla(EntityType.HORSE),
                mapOf("speed" to GeneSpec.Range(0.2, 0.3, 0.0, false)),
            )
        val service =
            catalog(
                mapOf(HORSE to horse.copy(stages = listOf(stage("baby", "foal", 5), stage("adult", "horse")))),
            )
        val clock = VirtualClock(1_000)
        val codec = IndividualCodec()
        val recorder = TurnRecorder()
        val models = FakeModelBackend()
        val binder =
            AnimalBinder(
                service,
                codec,
                { _, _ -> },
                clock,
                Now,
                { 600 },
                {},
                Appearance({ models }) {},
                simulation = { SimulationSettings(lod = LodSettings(fullRadius = Double.POSITIVE_INFINITY)) },
                modules = { listOf(recorder) },
                enabled = { false },
            )
        val spawner = CoreSpawner(service, codec, SeededRandom(1)) {}
        val body = checkNotNull(spawner.spawnBody(HORSE, Location(world, 0.0, 5.0, 0.0), null, emptyMap())).body
        val original = checkNotNull(codec.read(body.persistentDataContainer)).copy(stage = "baby")
        codec.write(body.persistentDataContainer, original)
        binder.bind(body)
        binder.think(clock.tick)
        clock.advanceTicks(10)
        binder.think(clock.tick)
        binder.animate()
        val live = checkNotNull(binder.get(body))
        assertEquals("baby", live.stage)
        assertTrue(live.genes.isEmpty() && live.personality.isEmpty())
        assertTrue(recorder.turns.isEmpty() && models.journal.none { it.startsWith("play") })
        binder.release(body)
        val saved = checkNotNull(codec.read(body.persistentDataContainer))
        assertTrue(original.genes.isNotEmpty())
        assertEquals(original.genes, saved.genes)
        assertEquals(original.personality, saved.personality)
    }
}

internal abstract class BinderFixture {
    protected val speed = GeneSpec.Range(0.2, 0.3, 0.0, false)
    protected val horse = species(HORSE, BodySpec.Vanilla(EntityType.HORSE), mapOf("speed" to speed))
    protected val content = mutableMapOf(HORSE to horse, DRAKE to species(DRAKE, BodySpec.Carrier(3.0, 1.8)))
    protected val service = catalog(content)
    protected val clock = VirtualClock(1_000)
    protected val codec = IndividualCodec()
    protected val removed = mutableListOf<Pair<Mob, Set<NamespacedId>>>()
    protected val logs = mutableListOf<String>()
    protected val models = FakeModelBackend()
    protected val recorder = TurnRecorder()
    protected val modules = mutableListOf<AnimalModule>(recorder)
    private val ambient = AnimalProfile("ambient", lifecycle = AnimalLifecycle.EPHEMERAL)
    protected val profiles = mutableMapOf("legacy" to AnimalProfile.LEGACY, "ambient" to ambient)

    protected lateinit var mock: ServerMock
    protected lateinit var location: Location
    protected lateinit var binder: AnimalBinder
    protected lateinit var spawner: CoreSpawner

    @BeforeEach
    fun setUp() {
        mock = MockBukkit.mock()
        val world = BodyWorld(mock).also(mock::addWorld)
        location = Location(world, 0.0, 5.0, 0.0)
        binder = newBinder()
        mock.pluginManager.registerEvents(BodyListener(binder), MockBukkit.createMockPlugin("MAnimals"))
        mock.pluginManager.registerEvents(recorder, MockBukkit.createMockPlugin())
        spawner = CoreSpawner(service, codec, SeededRandom(1), admitCarrier = { _, _, _ -> true }) { logs += it }
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    protected fun newBinder(scheduler: AnimalScheduler = Now) =
        AnimalBinder(
            service,
            codec,
            { mob, goals -> removed += mob to goals },
            clock,
            scheduler,
            { 600 },
            { logs += it },
            Appearance({ models }) { logs += it },
            // The tests run the animals at full detail; the levels of detail have their own tests (LodTest).
            simulation = { SimulationSettings(lod = LodSettings(fullRadius = Double.POSITIVE_INFINITY)) },
            modules = { modules },
            profiles = { profiles },
        )

    /** Puts the animal of [body] into the stage [name] with [ticks] lived in it, as an older save would. */
    protected fun putStage(
        body: Mob,
        name: String,
        ticks: Long = 0,
    ) {
        // The first turn of an animal stands for one tick on its own; give it before a test counts the ticks.
        binder.think(clock.tick)
        binder.update(checkNotNull(binder.get(body))) { it.copy(stage = name, stageTicks = ticks) }
        binder.refresh()
    }

    /** Lets [ticks] game ticks pass and serves the animals once, as the server does. */
    protected fun tick(ticks: Long) {
        clock.advanceTicks(ticks)
        binder.think(clock.tick)
    }

    protected fun draw(
        id: NamespacedId,
        vararg stages: StageSpec,
    ) {
        content[id] = checkNotNull(content[id]).copy(stages = stages.toList())
    }

    protected fun spawn(id: NamespacedId = HORSE): Mob {
        val animal = checkNotNull(spawner.spawn(id, location))
        val body =
            location.world.entities
                .filterIsInstance<Mob>()
                .single { codec.read(it.persistentDataContainer)?.id == animal.id }
        add(body)
        return body
    }

    protected fun add(entity: Entity) = mock.pluginManager.callEvent(EntityAddToWorldEvent(entity, location.world))

    protected fun unload(entity: Entity) =
        mock.pluginManager.callEvent(EntitiesUnloadEvent(location.chunk, listOf(entity)))

    protected fun saved(entity: Entity): Individual = checkNotNull(codec.read(entity.persistentDataContainer))

    protected fun live(entity: Entity): Individual = checkNotNull(binder.get(entity))
}

internal class AnimalAppearanceTest : BinderFixture() {
    @Test
    fun `animation visits at most the configured budget and rotates to remaining models`() {
        draw(HORSE, stage("adult", "test_bird"))
        repeat(67) { spawn() }
        clock.advanceTicks(2)
        binder.animate()
        assertEquals(64, played().size)
        binder.animate()
        assertEquals(67, played().size)
    }

    @Test
    fun `an animal wears the adult model with its parts hidden`() {
        draw(HORSE, stage("adult", "test_quadruped"), stage("old", "test_bird"))
        val body = spawn()

        assertEquals("test_quadruped", models.modelOn(body))
        assertEquals(
            listOf(
                "spawn test_quadruped",
                "scale test_quadruped 1.000",
                "visible test_quadruped part#saddle/leather false",
                "visible test_quadruped part#saddle/war false",
            ),
            models.journal,
        )
    }

    @Test
    @Tag("R-SKIN-01")
    fun `a skin redraws the animal with its own model and the plain look comes back`() {
        draw(HORSE, stage("adult", "test_quadruped"))
        content[HORSE] =
            content.getValue(HORSE).copy(
                skins = mapOf("bird" to CompiledSkin("bird", stages = mapOf("adult" to StageAppearance("test_bird")))),
            )
        val body = spawn()
        val animal = checkNotNull(binder.get(body))

        assertFalse(binder.setSkin(animal, "red"))
        assertTrue(binder.setSkin(animal, "bird"))
        assertEquals("test_bird", models.modelOn(body))
        assertEquals("bird", live(body).skin)
        assertTrue(binder.setSkin(checkNotNull(binder.get(body)), null))
        assertEquals("test_quadruped", models.modelOn(body))
        assertNull(live(body).skin)
        assertFalse(binder.setSkin(Individual(UUID(0, 1), HORSE, null, 1, emptyMap()), "bird"))
    }

    @Test
    @Tag("R-GEN-05")
    fun `the size gene scales the model of the stage`() {
        draw(HORSE, stage("baby", "test_quadruped", duration = 100, scale = 0.5), stage("adult", "test_bird"))
        content[HORSE] =
            content.getValue(HORSE).copy(genes = horse.genes + ("size" to GeneSpec.Range(0.85, 1.15, 0.0, false)))
        val body = spawn()
        putStage(body, "baby")
        tick(50)
        val size = (saved(body).genes.getValue("size") as Gene.Number).value

        assertEquals("test_quadruped", models.modelOn(body))
        assertEquals("scale test_quadruped %.3f".format(Locale.ROOT, 0.75 * size), models.journal.last())
    }

    @Test
    fun `without an adult model the last stage that has one is drawn`() {
        draw(HORSE, stage("baby", "test_quadruped"), stage("old", "test_bird"), stage("egg", null))

        assertEquals("test_bird", models.modelOn(spawn()))
    }

    @Test
    @Tag("R-LIFE-01")
    fun `an animal grows into the next stage and its model follows`() {
        draw(HORSE, stage("baby", "test_quadruped", duration = 100, scale = 0.5), stage("adult", "test_bird"))
        val body = spawn()
        putStage(body, "baby")
        assertEquals("test_quadruped", models.modelOn(body))

        tick(99)
        assertEquals("test_quadruped", models.modelOn(body))
        assertEquals(99, live(body).stageTicks)
        val before = models.journal.size

        tick(1)
        assertEquals("adult", live(body).stage)
        assertEquals("test_bird", models.modelOn(body))
        assertEquals(
            listOf("stop test_quadruped", "remove test_quadruped", "spawn test_bird", "scale test_bird 1.000"),
            models.journal.drop(before).filterNot { it.startsWith("visible") },
        )
    }

    @Test
    @Tag("R-LIFE-01")
    fun `an adult becomes old when its stage is over`() {
        draw(HORSE, stage("adult", "test_bird", duration = 50), stage("old", "test_quadruped"))
        val body = spawn()
        assertEquals("test_bird", models.modelOn(body))

        putStage(body, "adult")
        tick(50)

        assertEquals("old", live(body).stage)
        assertEquals("test_quadruped", models.modelOn(body))
    }

    @Test
    @Tag("R-LIFE-02")
    fun `the model grows smoothly through a stage`() {
        draw(HORSE, stage("baby", "test_quadruped", duration = 1_000, scale = 0.5), stage("adult", "test_bird"))
        val body = spawn()
        putStage(body, "baby")

        tick(500)
        // A turn that barely grows the animal does not touch the model again.
        tick(1)

        assertEquals(
            listOf("scale test_quadruped 0.500", "scale test_quadruped 0.750"),
            models.journal.filter { it.startsWith("scale test_quadruped") },
        )
    }

    @Test
    @Tag("R-TIME-01")
    fun `only the game ticks the animal is served age it`() {
        draw(HORSE, stage("baby", "test_quadruped", duration = 1_000), stage("adult", "test_bird"))
        val body = spawn()
        putStage(body, "baby")

        // Time passes on the server, but the animal is not ticked: nothing changes.
        clock.advanceTicks(100)
        assertEquals(0, live(body).stageTicks)

        // The tick that serves the animal stands for the whole gap (R-SIM-06).
        binder.think(clock.tick)
        assertEquals(100, live(body).stageTicks)
    }

    @Test
    @Tag("R-LIFE-03")
    fun `a delicacy shortens the growth of a young animal, up to a day`() {
        draw(HORSE, stage("baby", "test_quadruped", duration = 10_000), stage("adult", "test_bird"))
        content[HORSE] = checkNotNull(content[HORSE]).copy(growth = GrowthSpec(feedBonus = 600, maxBonusPerDay = 1_000))
        val body = spawn()
        putStage(body, "baby")

        binder.growOnFeed(live(body), favorite = true)
        assertEquals(600, live(body).stageTicks)
        assertEquals(600, live(body).bonusGiven)

        // The second mouthful only has the rest of the day.
        binder.growOnFeed(live(body), favorite = true)
        assertEquals(1_000, live(body).stageTicks)
        assertEquals(1_000, live(body).bonusGiven)

        // A day of delicacies is over, and food that is not a delicacy does nothing.
        binder.growOnFeed(live(body), favorite = true)
        assertEquals(1_000, live(body).stageTicks)
        binder.growOnFeed(live(body), favorite = false)
        assertEquals(1_000, live(body).stageTicks)
    }

    @Test
    @Tag("R-LIFE-03")
    fun `a delicacy does not shorten the life of an adult`() {
        draw(HORSE, stage("baby", "test_quadruped", duration = 10_000), stage("adult", "test_bird", duration = 10_000))
        content[HORSE] = checkNotNull(content[HORSE]).copy(growth = GrowthSpec(feedBonus = 600, maxBonusPerDay = 1_000))
        val body = spawn()

        binder.growOnFeed(live(body), favorite = true)

        assertEquals(0, live(body).stageTicks)
        assertEquals(0, live(body).bonusGiven)
    }

    @Test
    fun `a missing model leaves the vanilla look and one warning`() {
        draw(HORSE, stage("adult", "nothing"))
        val first = spawn()
        spawn()

        assertNull(models.modelOn(first))
        assertEquals(1, logs.count { "there is no model nothing" in it })
    }

    @Test
    fun `a carrier is visible to the server only while a model hides it`() {
        draw(DRAKE, stage("adult", "test_bird"))
        val body = spawn(DRAKE) as LivingEntity
        assertFalse(body.isInvisible)

        draw(DRAKE, stage("adult", "Not an id"))
        binder.refresh()
        assertTrue(body.isInvisible)
        assertNull(models.modelOn(body))
    }

    @Test
    @Tag("R-SPC-06")
    fun `a frozen animal and a stopped server have no model`() {
        draw(DRAKE, stage("adult", "test_bird"))
        draw(HORSE, stage("adult", "test_quadruped"))
        val drake = spawn(DRAKE) as LivingEntity
        val horseBody = spawn()

        val gone = checkNotNull(content.remove(DRAKE))
        binder.refresh()
        assertNull(models.modelOn(drake))
        assertTrue(drake.isInvisible)

        content[DRAKE] = gone
        binder.refresh()
        assertEquals("test_bird", models.modelOn(drake))

        binder.releaseAll()
        assertNull(models.modelOn(drake))
        assertNull(models.modelOn(horseBody))
        assertTrue(drake.isInvisible)
    }

    /** Moves the body [blocks] along x and lets the binder look at it two ticks later. */
    private fun move(
        body: Entity,
        blocks: Double,
    ) {
        body.teleport(body.location.add(blocks, 0.0, 0.0))
        clock.advanceTicks(2)
        binder.animate()
    }

    private fun played() = models.journal.filter { it.startsWith("play") || it.startsWith("stop") }

    @Test
    fun `profiles follow movement and keep playing after a skin change`() {
        draw(HORSE, stage("adult", "test_bird"))
        content[HORSE] =
            content.getValue(HORSE).copy(
                profile =
                    dev.roxandi.manimals.api.AnimationProfile(
                        mapOf("ground.idle" to "idle", "ground.move" to "walk", "ground.ride_walk" to "walk"),
                    ),
                skins =
                    mapOf(
                        "rest" to
                            CompiledSkin(
                                "rest",
                                stages = mapOf("adult" to StageAppearance(roles = mapOf("ground.move" to "idle"))),
                            ),
                    ),
            )
        val body = spawn()
        move(body, 0.0)
        move(body, 0.1)
        move(body, 0.1)
        assertTrue(binder.setSkin(checkNotNull(binder.get(body)), "rest"))
        move(body, 0.1)
        checkNotNull(binder.animatorOf(checkNotNull(binder.get(body)))).ride("ride_walk", 0.0, 0.0)
        move(body, 0.0)
        assertEquals(
            listOf(
                "play test_bird idle LOOP",
                "play test_bird walk LOOP",
                "play test_bird idle LOOP",
                "play test_bird walk LOOP",
            ),
            played().filter { it.startsWith("play") },
        )
    }

    @Test
    fun `the mounted gait overrides body motion until the driver leaves`() {
        draw(HORSE, stage("adult", "test_bird"))
        val body = spawn()
        val animator = checkNotNull(binder.animatorOf(checkNotNull(binder.get(body))))
        animator.ride("ride_gallop", 10.0, -6.0)
        move(body, 0.0)
        animator.ride(null, 0.0, 0.0)
        move(body, 0.0)
        assertEquals(listOf("play test_bird walk LOOP", "play test_bird idle LOOP"), played())
    }

    @Test
    fun `the movement picks the animation and the same one is not sent again`() {
        draw(HORSE, stage("adult", "test_bird"))
        val body = spawn()

        // The bird has no run, so it walks at any speed.
        listOf(0.0, 0.0, 0.1, 0.1, 1.0, 0.0).forEach { move(body, it) }

        assertEquals(
            listOf("play test_bird idle LOOP", "play test_bird walk LOOP", "play test_bird idle LOOP"),
            played(),
        )
    }

    @Test
    fun `a redrawn animal starts its animation again and one without a model has none`() {
        draw(HORSE, stage("adult", "test_bird"))
        val body = spawn()
        move(body, 0.0)
        // Nothing has passed since the last look.
        binder.animate()

        binder.refresh()
        move(body, 0.0)
        draw(HORSE, stage("adult", null))
        binder.refresh()
        move(body, 0.1)

        assertEquals(
            listOf(
                "play test_bird idle LOOP",
                "stop test_bird",
                "play test_bird idle LOOP",
                "stop test_bird",
            ),
            played(),
        )
    }
}

internal class AnimalBinderTest : BinderFixture() {
    @Test
    fun `freezing a previously served body removes its turns until thaw`() {
        val body = ambientBody()
        binder.think(1)
        assertEquals(1, binder.lastServed)
        content.remove(HORSE)
        binder.refresh()
        binder.think(2)
        assertEquals(0, binder.lastServed)
        assertEquals(0, binder.backlog)
        content[HORSE] = horse
        binder.refresh()
        binder.think(3)
        assertEquals(1, binder.lastServed)
        assertNotNull(binder.get(body))
    }

    @Test
    fun `queued interaction protection expires from the click and survives repeated lookups`() {
        val body = ambientBody()
        val id = live(body).id
        unload(body)
        val wakes = ResidentWakeups { _, _ -> true }
        binder.wakeups = wakes
        binder.think(10)
        add(body)
        PlayerInteractEntityEvent(mock.addPlayer(), body).callEvent()
        binder.think(100)
        repeat(3) { live(body) }
        wakes.runOne()
        binder.think(209)
        assertEquals(RetirementResult.PROTECTED, binder.retire(id).toCompletableFuture().join())
        binder.think(210)
        assertEquals(RetirementResult.RETIRED, binder.retire(id).toCompletableFuture().join())
    }

    @Test
    fun `missing profile lookup preserves the queued click deadline through thaw`() {
        val id = thawAfterQueuedClick(replace = false)
        binder.think(209)
        assertEquals(RetirementResult.PROTECTED, binder.retire(id).toCompletableFuture().join())
        binder.think(210)
        assertEquals(RetirementResult.RETIRED, binder.retire(id).toCompletableFuture().join())
    }

    @Test
    fun `missing profile lookup does not transfer a queued click to a replacement ID`() {
        val id = thawAfterQueuedClick(replace = true)
        binder.think(209)
        assertEquals(RetirementResult.RETIRED, binder.retire(id).toCompletableFuture().join())
    }

    private fun thawAfterQueuedClick(replace: Boolean): UUID {
        val body = ambientBody()
        unload(body)
        val original = saved(body)
        val wakes = ResidentWakeups { _, _ -> true }
        binder.wakeups = wakes
        binder.think(10)
        add(body)
        PlayerInteractEntityEvent(mock.addPlayer(), body).callEvent()
        assertEquals(original.id, wakes.pendingId(body))
        val profile = checkNotNull(profiles.remove("ambient"))
        binder.refresh()
        val id = if (replace) UUID.randomUUID() else original.id
        if (replace) codec.write(body.persistentDataContainer, original.copy(id = id))
        assertNull(binder.get(body))
        assertEquals(1, binder.tracked())
        assertNull(wakes.pendingId(body))
        binder.think(100)
        profiles["ambient"] = profile
        binder.refresh()
        assertEquals(id, wakes.pendingId(body))
        assertNull(binder.loaded(id))
        wakes.runOne()
        assertEquals(id, binder.loaded(id)?.id)
        return id
    }

    @Test
    fun `queued interaction protection does not follow another individual or body`() {
        val first = ambientBody()
        val second = ambientBody()
        unload(first)
        unload(second)
        val original = saved(first)
        val replacement = original.copy(id = UUID.randomUUID())
        val wakes = ResidentWakeups { _, _ -> true }
        binder.wakeups = wakes
        add(first)
        PlayerInteractEntityEvent(mock.addPlayer(), first).callEvent()
        codec.write(first.persistentDataContainer, replacement)
        codec.write(second.persistentDataContainer, original)
        add(first)
        add(second)
        repeat(2) { wakes.runOne() }
        assertEquals(RetirementResult.RETIRED, binder.retire(replacement.id).toCompletableFuture().join())
        assertEquals(RetirementResult.RETIRED, binder.retire(original.id).toCompletableFuture().join())
    }

    @Test
    fun `a resident with ordinary module state waits but a saved ownership section stays frozen`() {
        val body = ambientBody()
        unload(body)
        val original = saved(body)
        val section = body.persistentDataContainer.adapterContext.newPersistentDataContainer()
        val wakes = ResidentWakeups { _, _ -> true }
        binder.wakeups = wakes
        codec.write(body.persistentDataContainer, original.copy(sections = mapOf(recorder.id to section)))
        add(body)
        assertEquals(1, wakes.size)
        binder.release(body)
        val ownership = NamespacedId.of("ownership")
        codec.write(body.persistentDataContainer, original.copy(sections = mapOf(ownership to section)))
        add(body)
        assertEquals(0, wakes.size)
        assertNull(binder.loaded(original.id))
        assertEquals(1, binder.tracked())
    }

    @Test
    fun `a queued restore cannot bind a replacement individual or defer its legacy profile`() {
        val body = spawn()
        unload(body)
        val original = saved(body)
        val ambient = AnimalProfile("ambient", lifecycle = AnimalLifecycle.EPHEMERAL)
        codec.write(body.persistentDataContainer, original.copy(profile = ambient))
        val wakes = ResidentWakeups { _, _ -> true }
        binder.wakeups = wakes
        add(body)
        assertEquals(1, wakes.size)
        assertNull(binder.loaded(original.id))
        val replacement = original.copy(id = UUID.randomUUID())
        codec.write(body.persistentDataContainer, replacement)
        wakes.runOne()
        assertEquals(0, binder.tracked())
        add(body)
        assertEquals(replacement.id, binder.loaded(replacement.id)?.id)
        assertEquals(0, wakes.size)
    }

    @Test
    fun `removal in a materialization hook cannot reverse events or leave a later cache active`() {
        val spawned = checkNotNull(spawner.spawnBody(HORSE, location, null, emptyMap()))
        val body = spawned.body
        val id = spawned.animal.id
        val cache = mutableSetOf<UUID>()
        var lateBinds = 0
        modules +=
            object : AnimalModule {
                override val id = NamespacedId.of("remove")

                override fun onMaterialize(animal: Animal) {
                    body.remove()
                    binder.release(body)
                    cache += animal.id
                }

                override fun onDematerialize(animal: Animal) {
                    cache -= animal.id
                }
            }
        modules +=
            object : AnimalModule {
                override val id = NamespacedId.of("late")

                override fun onMaterialize(animal: Animal) {
                    lateBinds++
                }
            }
        binder.bind(body)
        assertEquals(listOf("$id:SPAWN", "$id:UNLOAD"), recorder.events)
        assertEquals(listOf("bind", "unbind"), recorder.hooks)
        assertEquals(0, lateBinds)
        assertTrue(cache.isEmpty())
        assertNull(binder.loaded(id))
    }

    @Test
    fun `a native pig saddle survives retirement after interaction protection expires`() {
        val pig = NamespacedId.of("pig")
        content[pig] = species(pig, BodySpec.Vanilla(EntityType.PIG))
        val body = ambientBody(pig) as Pig
        val id = live(body).id
        PlayerInteractEntityEvent(mock.addPlayer(), body).callEvent()
        body.setSaddle(true)
        binder.think(10_000)
        assertEquals(RetirementResult.PROTECTED, binder.retire(id).toCompletableFuture().join())
        assertTrue(body.isValid && body.hasSaddle())
        body.setSaddle(false)
        assertEquals(RetirementResult.RETIRED, binder.retire(id).toCompletableFuture().join())
    }

    @Test
    fun `native carried equipment protects an otherwise empty animal`() {
        val body = ambientBody()
        val id = live(body).id
        body.equipment.setItemInMainHand(ItemStack(Material.DIAMOND))
        assertEquals(RetirementResult.PROTECTED, binder.retire(id).toCompletableFuture().join())
        assertEquals(Material.DIAMOND, body.equipment.itemInMainHand.type)
        assertTrue(body.isValid)
    }

    @Test
    fun `freeze thaw and repeated body notifications only publish real transitions`() {
        val body = spawn()
        val id = live(body).id
        repeat(2) {
            add(body)
            binder.refresh()
        }
        content.remove(HORSE)
        repeat(2) { binder.refresh() }
        assertNull(binder.loaded(id))
        assertEquals(RetirementResult.UNAVAILABLE, binder.retire(id).toCompletableFuture().join())
        unload(body)
        add(body)
        content[HORSE] = horse
        repeat(2) { binder.refresh() }
        repeat(2) { unload(body) }
        repeat(2) { add(body) }
        repeat(2) { binder.forget(body) }
        assertEquals(
            listOf("SPAWN", "FREEZE", "THAW", "UNLOAD", "RESTORE", "DEATH").map { "$id:$it" },
            recorder.events,
        )
        assertEquals(listOf("bind", "unbind", "bind", "unbind", "bind", "unbind", "death"), recorder.hooks)
    }

    private fun ambientBody(species: NamespacedId = HORSE): Mob {
        val source = CoreSpawner(service, codec, SeededRandom(2), profiles = binder.policies) {}
        val body = checkNotNull(source.spawnBody(species, location, null, emptyMap(), "ambient")).body
        add(body)
        return body as Mob
    }

    @Test
    @Tag("MA-S07")
    fun `one hundred retirements drop the body and never publish death or loot`() {
        repeat(100) {
            val body = ambientBody()
            val id = live(body).id
            assertEquals(RetirementResult.RETIRED, binder.retire(id).toCompletableFuture().join())
            assertEquals(RetirementResult.UNAVAILABLE, binder.retire(id).toCompletableFuture().join())
            assertFalse(body.isValid || body.hasIndividual)
            assertEquals(0, binder.tracked())
            assertEquals(listOf("bind", "unbind", "retire"), recorder.hooks)
            assertEquals(listOf("$id:SPAWN", "$id:RETIRE", "$id:EXPLICIT"), recorder.events)
            recorder.hooks.clear()
            recorder.events.clear()
        }
    }

    @Test
    fun `retirement protects persistent named hurt interacting and journaled animals`() {
        fun protected(body: Mob) {
            val id = live(body).id
            assertEquals(RetirementResult.PROTECTED, binder.retire(id).toCompletableFuture().join())
            assertEquals(id, binder.loaded(id)?.id)
            assertTrue(body.isValid && body.hasIndividual)
        }
        protected(spawn())
        protected(ambientBody().also { it.customName(Component.text("Bert")) })
        protected(ambientBody().also { it.noDamageTicks = 1 })
        protected(ambientBody().also { (it as Horse).inventory.saddle = ItemStack(Material.SADDLE) })
        val clicked = ambientBody()
        PlayerInteractEntityEvent(mock.addPlayer(), clicked).callEvent()
        protected(clicked)
        binder.think(10_000)
        assertEquals(RetirementResult.RETIRED, binder.retire(live(clicked).id).toCompletableFuture().join())
        for (section in listOf("rp-documents", "bags", "taming", "ownership", "storage")) {
            val body = ambientBody()
            val key = NamespacedId.of(section)
            val animal = live(body)
            val sectionData = body.persistentDataContainer.adapterContext.newPersistentDataContainer()
            binder.update(animal) { it.copy(sections = mapOf(key to sectionData)) }
            val result = binder.retire(animal.id).toCompletableFuture().join()
            assertTrue(result != RetirementResult.RETIRED && body.isValid && body.hasIndividual)
        }
    }

    @Test
    fun `unload resolves queued retirement without removing a later binding`() {
        val jobs = mutableListOf<() -> Unit>()
        val delayed =
            object : AnimalScheduler by Now {
                override fun runOnEntity(
                    entity: Entity,
                    task: () -> Unit,
                ) {
                    jobs += task
                }
            }
        val body = ambientBody()
        val id = live(body).id
        binder.release(body)
        val other = newBinder(delayed)
        other.bind(body)
        val result = other.retire(id).toCompletableFuture()
        assertFalse(result.isDone)
        assertEquals(RetirementResult.PROTECTED, other.retire(id).toCompletableFuture().join())
        other.release(body)
        assertEquals(RetirementResult.UNAVAILABLE, result.getNow(null))
        other.bind(body)
        jobs.single()()
        assertEquals(id, other.loaded(id)?.id)
        assertTrue(body.isValid)
    }

    @Test
    @Tag("R-SPC-04")
    fun `binding takes the goals of the species away, once`() {
        val body = spawn()
        add(body)
        live(body)
        assertEquals(listOf<Pair<Mob, Set<NamespacedId>>>(body to setOf(PANIC)), removed)

        location.world.spawnEntity(location, EntityType.COW).also(::add)
        assertEquals(1, removed.size)
    }

    @Test
    fun `the index resolves the individual only while its separate body is bound`() {
        val body = spawn()
        val animal = live(body)
        assertTrue(body.uniqueId != animal.id)
        assertNull(binder.loaded(body.uniqueId))
        assertEquals(animal, binder.loaded(animal.id))
        unload(body)
        assertNull(binder.loaded(animal.id))
        add(body)
        assertEquals(body, binder.loaded(animal.id)?.let(binder::bodyOf))
    }

    @Test
    fun `a group loaded together spreads periodic PDC writes across turns`() {
        val bodies = List(25) { spawn() }
        clock.advanceTicks(600)
        var savedCount = 0
        for (tick in 600L..650L) {
            binder.think(tick)
            val total = bodies.count { saved(it).seenAt != null }
            assertTrue(total - savedCount <= 8)
            savedCount = total
        }
        assertEquals(bodies.size, savedCount)
    }

    @Test
    @Tag("R-SIM-08")
    fun `a loaded animal is saved when the flush period passes`() {
        val body = spawn()
        clock.advanceTicks(599)
        binder.think(599)
        assertEquals(0, saved(body).loadedTicks)
        assertNull(saved(body).seenAt)

        clock.advanceTicks(1)
        binder.think(600)
        assertEquals(600, saved(body).loadedTicks)
        assertEquals(1_600, saved(body).seenAt)

        clock.advanceTicks(100)
        binder.think(700)
        assertEquals(600, saved(body).loadedTicks)
        assertEquals(700, live(body).loadedTicks)
    }

    @Test
    @Tag("R-SIM-08")
    fun `an unloaded animal is saved and comes back as it was`() {
        val body = spawn()
        clock.advanceTicks(50)
        val before = live(body)
        unload(body)
        assertEquals(50, saved(body).loadedTicks)

        // The time of an unloaded chunk is not the time of the animal.
        clock.advanceTicks(10_000)
        add(body)
        assertEquals(before.copy(seenAt = 1_050), live(body))
        assertEquals(2, removed.size)
    }

    @Test
    @Tag("R-SIM-10")
    fun `regional animation follows a single binding and stops after release`() {
        val pending = mutableListOf<() -> Unit>()
        val regions =
            object : AnimalScheduler by Now {
                override val independentRegions = true

                override fun runOnEntityLater(
                    entity: Entity,
                    delay: Long,
                    task: () -> Unit,
                ) {
                    assertEquals(2L, delay)
                    pending += task
                }
            }
        draw(HORSE, stage("adult", "test_quadruped"))
        val body = spawn()
        binder.release(body)
        val regional = newBinder(regions)
        regional.bind(body)
        regional.refresh()
        regional.animate()
        assertEquals(1, pending.size)
        pending.removeAt(0).invoke()
        assertEquals(1, pending.size)
        regional.release(body)
        pending.removeAt(0).invoke()
        assertTrue(pending.isEmpty())
    }

    @Test
    @Tag("R-SIM-10")
    fun `shutdown saves owned bodies and leaves foreign bodies untouched`() {
        val local = spawn()
        val foreign = spawn()
        binder.releaseAll()
        var moved = false
        val regions =
            object : AnimalScheduler by Now {
                override val independentRegions = true

                override fun owns(entity: Entity) = !moved || entity === local
            }
        val regional = newBinder(regions)
        regional.bind(local)
        regional.bind(foreign)
        val stale = checkNotNull(regional.get(foreign))
        moved = true
        assertNull(regional.get(foreign))
        assertNull(regional.loaded(stale.id))
        assertNull(regional.bodyOf(stale))
        assertNull(regional.individualOf(stale))
        assertNull(regional.modelOf(stale))
        assertNull(regional.trackerOf(stale))
        assertNull(regional.animatorOf(stale))
        assertEquals(stale.needs, regional.needsOf(stale))
        assertEquals(stale.weight, regional.weightOf(stale))
        assertFalse(regional.setSkin(stale, "missing"))
        regional.growOnFeed(stale, true)
        val owned = checkNotNull(regional.get(local))
        assertEquals(local, regional.bodyOf(owned))
        assertEquals(owned.needs, regional.needsOf(owned))
        assertEquals(owned.weight, regional.weightOf(owned))
        var served = false
        regional.onAnimal(owned.id) { served = true }
        assertTrue(served)
        regional.update(stale) { error("foreign mutation") }
        clock.advanceTicks(20)
        regional.releaseAll()
        regional.onAnimal(owned.id) { error("released") }
        assertEquals(20L, saved(local).loadedTicks)
        assertEquals(0L, saved(foreign).loadedTicks)
        assertTrue(logs.any { "ownership" in it })
    }

    @Test
    @Tag("R-SIM-08")
    fun `removal and a stopping server save too`() {
        val first = spawn()
        val second = spawn()
        clock.advanceTicks(10)
        mock.pluginManager.callEvent(EntityRemoveFromWorldEvent(first, location.world))
        assertEquals(10, saved(first).loadedTicks)

        clock.advanceTicks(10)
        binder.releaseAll()
        assertEquals(10, saved(first).loadedTicks)
        assertEquals(20, saved(second).loadedTicks)
        assertEquals(listOf("SPAWN", "SPAWN", "REMOVE", "SHUTDOWN"), recorder.events.map { it.substringAfter(':') })
    }

    @Test
    @Tag("R-SPC-01")
    fun `saving keeps the numbers outside new bounds`() {
        val body = spawn()
        val own = saved(body).genes.getValue("speed")
        content[HORSE] = horse.copy(genes = mapOf("speed" to GeneSpec.Range(0.5, 0.6, 0.0, false)))
        binder.refresh()

        assertEquals(Gene.Number(0.5), live(body).genes["speed"])
        tick(1)
        unload(body)
        clock.advanceTicks(10)
        binder.bind(body)
        assertEquals(listOf(false, true), recorder.turns.map { it.catchUp })
        assertEquals(listOf(Gene.Number(0.5), Gene.Number(0.5)), recorder.turns.map { it.animal.genes["speed"] })
        assertEquals(own, saved(body).genes["speed"])
    }

    @Test
    @Tag("R-SPC-01")
    fun `a gene the species got later is rolled from the seed of the animal`() {
        val body = spawn()
        val untouched = body.persistentDataContainer
        val original = checkNotNull(codec.read(untouched))
        content[HORSE] =
            horse.copy(genes = horse.genes + ("jump" to speed) + ("color" to GeneSpec.Alleles(listOf("W", "B"))))
        binder.refresh()
        val rolled = saved(body).genes
        assertTrue((rolled.getValue("jump") as Gene.Number).value in 0.2..0.3)
        assertNotNull(rolled["color"])
        assertEquals(original.genes["speed"], rolled["speed"])

        // The same animal rolls the same value, whatever the order of the genes.
        codec.write(body.persistentDataContainer, original)
        content[HORSE] = horse.copy(genes = mapOf("jump" to speed) + horse.genes)
        val again = newBinder()
        again.bind(body)
        assertEquals(rolled["jump"], saved(body).genes["jump"])
    }

    @Test
    @Tag("R-SPC-06")
    fun `a frozen animal keeps its data and its time stops`() {
        val body = spawn()
        clock.advanceTicks(100)
        content.remove(HORSE)
        binder.refresh()
        assertNull(binder.get(body))
        val frozen = saved(body)
        assertEquals(100, frozen.loadedTicks)

        clock.advanceTicks(5_000)
        binder.think(5_000)
        unload(body)
        add(body)
        assertEquals(frozen, saved(body))
        assertEquals(1, removed.size)
        assertEquals(1, logs.count { "frozen" in it }, logs.toString())

        content[HORSE] = horse
        binder.refresh()
        clock.advanceTicks(1)
        assertEquals(101, live(body).loadedTicks)
        assertEquals(2, removed.size)
    }

    @Test
    fun `an animal is saved before it moves to another world`() {
        val body = spawn()
        clock.advanceTicks(10)
        mock.pluginManager.callEvent(EntityTeleportEvent(body, location, location))
        assertEquals(10, saved(body).loadedTicks)

        clock.advanceTicks(10)
        mock.pluginManager.callEvent(EntityPortalEvent(body, location, location, 0))
        assertEquals(20, saved(body).loadedTicks)
    }

    @Test
    fun `an entity that left the world is read but not kept`() {
        val body = spawn()
        unload(body)
        body.remove()
        clock.advanceTicks(10)
        assertEquals(0, live(body).loadedTicks)
        assertEquals(1, removed.size)
    }

    @Test
    @Tag("R-SPC-02")
    fun `a carrier is an invisible pig scaled into the hitbox`() {
        val body = spawn(DRAKE) as Pig
        assertTrue(body.isInvisible)
        assertTrue(body.isSilent)
        assertFalse(body.isAware)
        assertTrue(body.isAdult)
        assertEquals(2.0, body.getAttribute(Attribute.SCALE)?.baseValue)

        content[DRAKE] = species(DRAKE, BodySpec.Carrier(0.9, 5.0))
        binder.refresh()
        assertEquals(1.0, body.getAttribute(Attribute.SCALE)?.baseValue)

        // A species that changed its body does not change the entities it already has.
        val horseBody = spawn() as LivingEntity
        content[HORSE] = species(HORSE, BodySpec.Carrier(1.0, 1.0))
        binder.refresh()
        assertFalse(horseBody.isInvisible)
    }

    @Test
    fun `a carrier is not a pig to players`() {
        val carrier = spawn(DRAKE)
        val horseBody = spawn()
        val player = mock.addPlayer()
        val onCarrier = PlayerInteractEntityEvent(player, carrier)
        val onHorse = PlayerInteractEntityEvent(player, horseBody)
        mock.pluginManager.callEvent(onCarrier)
        mock.pluginManager.callEvent(onHorse)
        assertTrue(onCarrier.isCancelled)
        assertFalse(onHorse.isCancelled)

        val source = DamageSource.builder(DamageType.GENERIC).build()
        val carrierDeath = EntityDeathEvent(carrier, source, mutableListOf(ItemStack.empty()), 3)
        val horseDeath = EntityDeathEvent(horseBody, source, mutableListOf(ItemStack.empty()), 3)
        mock.pluginManager.callEvent(carrierDeath)
        mock.pluginManager.callEvent(horseDeath)
        assertTrue(carrierDeath.drops.isEmpty())
        assertEquals(0, carrierDeath.droppedExp)
        assertEquals(1, horseDeath.drops.size)
        assertEquals(3, horseDeath.droppedExp)
    }

    @Test
    fun `the body of an animal does not transform`() {
        val body = spawn()
        val vanilla = location.world.spawnEntity(location, EntityType.PIG) as LivingEntity

        fun transform(entity: Entity) =
            EntityTransformEvent(entity, listOf(vanilla), EntityTransformEvent.TransformReason.LIGHTNING)
                .also(mock.pluginManager::callEvent)

        assertTrue(transform(body).isCancelled)
        // A frozen animal keeps its data, so its body stays too.
        content.clear()
        assertTrue(transform(body).isCancelled)
        assertFalse(transform(vanilla).isCancelled)
    }
}
