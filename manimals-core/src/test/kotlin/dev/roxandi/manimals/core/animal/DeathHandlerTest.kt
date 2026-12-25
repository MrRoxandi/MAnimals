package dev.roxandi.manimals.core.animal

import dev.roxandi.manimals.api.AnimalDeathEvent
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.DeathCauses
import dev.roxandi.manimals.api.DropSpec
import dev.roxandi.manimals.api.DropTable
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.api.providers.LootContext
import dev.roxandi.manimals.api.providers.LootProvider
import dev.roxandi.manimals.core.items.CoreItemProviders
import dev.roxandi.manimals.core.scheduler.AnimalScheduler
import dev.roxandi.manimals.testkit.FakeModelBackend
import dev.roxandi.manimals.testkit.SeededRandom
import dev.roxandi.manimals.testkit.VirtualClock
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.damage.DamageSource
import org.bukkit.damage.DamageType
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.LivingEntity
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityDeathEvent
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock

private val HORSE = NamespacedId.of("horse")
private val PANIC = NamespacedId.of("minecraft", "panic")
private val BEEF = ItemRef("minecraft", "beef")

private object AtOnce : AnimalScheduler {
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

private fun species(
    drops: DropTable = DropTable(),
    deathLoot: ItemRef? = null,
) = CompiledSpecies(
    id = HORSE,
    name = null,
    body = BodySpec.Vanilla(EntityType.HORSE),
    movement = MovementClass.GROUND,
    stages = emptyList(),
    modules = emptyList(),
    animations = emptyMap(),
    animationFallback = emptyMap(),
    tags = emptySet(),
    genes = emptyMap(),
    personality = emptyMap(),
    breeds = emptyMap(),
    cosmeticSlots = emptyMap(),
    maxAttached = null,
    removedGoals = setOf(PANIC),
    drops = drops,
    deathLoot = deathLoot,
)

// The test sets the last damage by hand: the dead body is not really damaged.
@Suppress("DEPRECATION")
class DeathHandlerTest {
    private val content = mutableMapOf(HORSE to species())
    private val service =
        object : Species {
            override fun get(id: NamespacedId): CompiledSpecies? = content[id]

            override fun all(): Collection<CompiledSpecies> = content.values
        }
    private val clock = VirtualClock(1_000)
    private val codec = IndividualCodec()
    private val fired = mutableListOf<AnimalDeathEvent>()

    private lateinit var mock: ServerMock
    private lateinit var location: Location
    private lateinit var binder: AnimalBinder
    private lateinit var spawner: CoreSpawner

    @BeforeEach
    fun setUp() {
        mock = MockBukkit.mock()
        val world = BodyWorld(mock).also(mock::addWorld)
        location = Location(world, 0.0, 5.0, 0.0)
        binder =
            AnimalBinder(
                species = service,
                codec = codec,
                goals = { _, _ -> },
                clock = clock,
                scheduler = AtOnce,
                flushPeriod = { 600 },
                log = {},
                appearance = Appearance({ FakeModelBackend() }, log = {}),
            )
        spawner = CoreSpawner(service, codec, SeededRandom(1), log = {})
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun handler(loot: List<LootProvider> = emptyList()): DeathHandler =
        DeathHandler(binder, service, CoreItemProviders(), { loot }) { fired += it }

    private fun DeathHandler.handle(event: EntityDeathEvent): Boolean {
        val finish = prepare(event) ?: return false
        finish()
        return true
    }

    private fun spawn(): LivingEntity {
        val body = checkNotNull(spawner.spawnBody(HORSE, location, null, emptyMap())).body as LivingEntity
        binder.bind(body)
        return body
    }

    private fun death(
        body: LivingEntity,
        drops: MutableList<ItemStack> = mutableListOf(ItemStack(Material.LEATHER)),
    ) = EntityDeathEvent(body, DamageSource.builder(DamageType.GENERIC).build(), drops, 3)

    /** A hit of [damager] that the body remembers as its last damage. */
    private fun hit(
        body: LivingEntity,
        damager: Entity,
    ) = EntityDamageByEntityEvent(damager, body, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1.0)

    @Test
    fun `a later highest listener can still prevent death cleanup`() {
        val plugin = MockBukkit.createMockPlugin()
        mock.pluginManager.registerEvents(BodyListener(binder, handler()), plugin)
        mock.pluginManager.registerEvents(
            object : org.bukkit.event.Listener {
                @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
                fun cancel(event: EntityDeathEvent) {
                    event.isCancelled = true
                }
            },
            plugin,
        )
        val event = death(spawn())
        mock.pluginManager.callEvent(event)
        assertTrue(event.isCancelled)
        assertTrue(fired.isEmpty())
        assertEquals(1, binder.tracked())
    }

    @Test
    fun `cancelled death leaves the animal and its drops alone`() {
        mock.pluginManager.registerEvents(BodyListener(binder, handler()), MockBukkit.createMockPlugin())
        val body = spawn()
        val event = death(body)
        event.isCancelled = true
        mock.pluginManager.callEvent(event)
        assertTrue(fired.isEmpty())
        assertEquals(1, event.drops.size)
        assertEquals(1, binder.tracked())
    }

    @Test
    @Tag("R-HLTH-04")
    fun `a player kill is published once with its cause, killer and place`() {
        val body = spawn()
        val player = mock.addPlayer()
        body.setLastDamageCause(hit(body, player))

        assertTrue(handler().handle(death(body)))

        assertEquals(1, fired.size)
        val published = fired.single()
        assertEquals(DeathCauses.PLAYER, published.cause)
        assertEquals(player, published.killer)
        assertEquals(body.location, published.location)
        assertEquals(checkNotNull(binder.get(body)).id, published.animal.id)
    }

    @Test
    @Tag("R-HLTH-04")
    fun `the last damage decides the cause of a death without a module`() {
        val body = spawn()
        body.setLastDamageCause(EntityDamageEvent(body, EntityDamageEvent.DamageCause.FALL, 1.0))
        handler().handle(death(body))
        assertEquals(DeathCauses.ENVIRONMENT, fired.single().cause)
        assertNull(fired.single().killer)

        val starving = spawn()
        starving.setLastDamageCause(EntityDamageEvent(starving, EntityDamageEvent.DamageCause.STARVATION, 1.0))
        handler().handle(death(starving))
        assertEquals(DeathCauses.STARVATION, fired.last().cause)
    }

    @Test
    @Tag("R-HLTH-04")
    fun `a lethal hit of a module names the cause of the death`() {
        val body = spawn()
        val animal = checkNotNull(binder.get(body))
        binder.update(animal) { it.copy(deathCause = DeathCauses.STARVATION) }
        handler().handle(death(body))
        assertEquals(DeathCauses.STARVATION, fired.single().cause)
    }

    @Test
    @Tag("R-HLTH-05")
    fun `a species without a table keeps the vanilla drops`() {
        val event = death(spawn())
        handler().handle(event)
        assertEquals(listOf(Material.LEATHER), event.drops.map { it.type })
        assertEquals(3, event.droppedExp)
    }

    @Test
    @Tag("R-HLTH-05")
    fun `the own drops replace the vanilla ones`() {
        content[HORSE] = species(DropTable(listOf(DropSpec(BEEF, 2..2))))
        val event = death(spawn())

        handler().handle(event)

        assertEquals(listOf(Material.BEEF), event.drops.map { it.type })
        assertEquals(2, event.drops.single().amount)
        assertEquals(3, event.droppedExp)
    }

    @Test
    @Tag("R-BRG-06")
    fun `a loot provider gets the context of the animal and wins over the own drops`() {
        content[HORSE] =
            species(
                DropTable(listOf(DropSpec(BEEF, 2..2))),
                deathLoot = ItemRef("roseloot", "horse"),
            )
        val body = spawn()
        val animal = checkNotNull(binder.get(body))
        binder.update(animal) { it.copy(weight = 0.5) }
        val player = mock.addPlayer()
        body.setLastDamageCause(hit(body, player))
        val provider = mockk<LootProvider>()
        every { provider.namespace } returns "roseloot"
        val context = slot<LootContext>()
        every { provider.drop("horse", capture(context)) } returns true
        val event = death(body)

        handler(listOf(provider)).handle(event)

        verify(exactly = 1) { provider.drop("horse", any()) }
        assertEquals(HORSE, context.captured.species.id)
        assertEquals(0.5, context.captured.weight)
        assertEquals(DeathCauses.PLAYER, context.captured.cause)
        assertEquals(player, context.captured.killer)
        assertEquals(body, context.captured.entity)
        assertTrue(event.drops.isEmpty())
    }

    @Test
    @Tag("R-BRG-06")
    fun `a provider without the table leaves the own drops`() {
        content[HORSE] = species(DropTable(listOf(DropSpec(BEEF))), deathLoot = ItemRef("roseloot", "horse"))
        val provider = mockk<LootProvider>()
        every { provider.namespace } returns "roseloot"
        every { provider.drop("horse", any()) } returns false
        val event = death(spawn())

        val finish = checkNotNull(handler(listOf(provider)).prepare(event))
        verify(exactly = 0) { provider.drop(any(), any()) }
        finish()
        val items = location.world.entities.filterIsInstance<org.bukkit.entity.Item>()
        assertEquals(listOf(Material.BEEF), items.map { it.itemStack.type })
    }

    @Test
    fun `a death of something that is not an animal is not ours`() {
        val vanilla = location.world.spawnEntity(location, EntityType.PIG) as LivingEntity
        assertTrue(!handler().handle(death(vanilla)))
        assertTrue(fired.isEmpty())
    }
}
