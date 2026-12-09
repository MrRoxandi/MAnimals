package dev.roxandi.manimals.core.animal

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.StageSpec
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.testkit.FakeModelBackend
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.manimals.testkit.VirtualClock
import org.bukkit.Location
import org.bukkit.attribute.Attribute
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.entity.Pig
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

class AnimalBinderTest {
    private val speed = GeneSpec.Range(0.2, 0.3, 0.0, false)
    private val horse = species(HORSE, BodySpec.Vanilla(EntityType.HORSE), mapOf("speed" to speed))
    private val content = mutableMapOf(HORSE to horse, DRAKE to species(DRAKE, BodySpec.Carrier(3.0, 1.8)))
    private val service =
        object : Species {
            override fun get(id: NamespacedId): CompiledSpecies? = content[id]

            override fun all(): Collection<CompiledSpecies> = content.values
        }
    private val clock = VirtualClock(1_000)
    private val codec = IndividualCodec()
    private val removed = mutableListOf<Pair<Mob, Set<NamespacedId>>>()
    private val logs = mutableListOf<String>()
    private val models = FakeModelBackend()

    private lateinit var mock: ServerMock
    private lateinit var location: Location
    private lateinit var binder: AnimalBinder
    private lateinit var spawner: CoreSpawner

    @BeforeEach
    fun setUp() {
        mock = MockBukkit.mock()
        val world = BodyWorld(mock).also(mock::addWorld)
        location = Location(world, 0.0, 5.0, 0.0)
        binder = newBinder()
        mock.pluginManager.registerEvents(BodyListener(binder), MockBukkit.createMockPlugin("MAnimals"))
        spawner = CoreSpawner(service, codec, SeededRandom(1)) { logs += it }
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun newBinder() =
        AnimalBinder(
            service,
            codec,
            { mob, goals -> removed += mob to goals },
            clock,
            Now,
            { 600 },
            { logs += it },
            Appearance({ models }) { logs += it },
        )

    private fun stage(
        name: String,
        model: String?,
    ) = StageSpec(name, model, null, 1.0, null, null)

    private fun draw(
        id: NamespacedId,
        vararg stages: StageSpec,
    ) {
        content[id] = checkNotNull(content[id]).copy(stages = stages.toList())
    }

    @Test
    fun `an animal wears the adult model with its parts hidden`() {
        draw(HORSE, stage("adult", "test_quadruped"), stage("old", "test_bird"))
        val body = spawn()

        assertEquals("test_quadruped", models.modelOn(body))
        assertEquals(
            listOf(
                "spawn test_quadruped",
                "visible test_quadruped part#saddle/leather false",
                "visible test_quadruped part#saddle/war false",
            ),
            models.journal,
        )
    }

    @Test
    fun `without an adult model the last stage that has one is drawn`() {
        draw(HORSE, stage("baby", "test_quadruped"), stage("old", "test_bird"), stage("egg", null))

        assertEquals("test_bird", models.modelOn(spawn()))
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

    private fun spawn(id: NamespacedId = HORSE): Mob {
        val animal = checkNotNull(spawner.spawn(id, location))
        val body =
            location.world.entities
                .filterIsInstance<Mob>()
                .single { codec.read(it.persistentDataContainer)?.id == animal.id }
        add(body)
        return body
    }

    private fun add(entity: Entity) = mock.pluginManager.callEvent(EntityAddToWorldEvent(entity, location.world))

    private fun unload(entity: Entity) =
        mock.pluginManager.callEvent(EntitiesUnloadEvent(location.chunk, listOf(entity)))

    private fun saved(entity: Entity): Individual = checkNotNull(codec.read(entity.persistentDataContainer))

    private fun live(entity: Entity): Individual = checkNotNull(binder.get(entity))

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
    @Tag("R-SIM-08")
    fun `a loaded animal is saved when the flush period passes`() {
        val body = spawn()
        clock.advanceTicks(599)
        binder.flushDue()
        assertEquals(0, saved(body).loadedTicks)
        assertNull(saved(body).seenAt)

        clock.advanceTicks(1)
        binder.flushDue()
        assertEquals(600, saved(body).loadedTicks)
        assertEquals(1_600, saved(body).seenAt)

        clock.advanceTicks(100)
        binder.flushDue()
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
    }

    @Test
    @Tag("R-SPC-01")
    fun `saving keeps the numbers outside new bounds`() {
        val body = spawn()
        val own = saved(body).genes.getValue("speed")
        content[HORSE] = horse.copy(genes = mapOf("speed" to GeneSpec.Range(0.5, 0.6, 0.0, false)))
        binder.refresh()

        assertEquals(Gene.Number(0.5), live(body).genes["speed"])
        unload(body)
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
        binder.flushDue()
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
