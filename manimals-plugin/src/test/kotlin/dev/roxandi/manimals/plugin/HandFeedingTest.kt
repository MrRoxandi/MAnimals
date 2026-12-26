package dev.roxandi.manimals.plugin

import dev.roxandi.manimals.adapter.inventory.AnimalCard
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.core.MAnimalsCore
import dev.roxandi.manimals.core.animal.AnimalBinder
import dev.roxandi.manimals.core.animal.GoalController
import dev.roxandi.manimals.core.animal.Individual
import dev.roxandi.manimals.core.animal.IndividualCodec
import dev.roxandi.manimals.modules.BuiltinModules
import dev.roxandi.manimals.modules.ownership.OwnershipModule
import dev.roxandi.manimals.modules.storage.StorageModule
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Vector
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import java.util.UUID

class FeedingWithoutNeedsTest {
    @Test
    fun `a favorite still tames without changing dormant hunger or weight`() {
        val server =
            MockBukkit.mock(
                object : ServerMock() {
                    override fun isOwnedByCurrentRegion(entity: Entity) = true
                },
            )
        try {
            val plugin = MockBukkit.createMockPlugin("MAnimals")
            val root = plugin.dataFolder
            root.resolve("modules").mkdirs()
            root.resolve("modules/needs.yaml").writeText("enabled: false")
            root.resolve("config.yml").writeText("taming: {feeding: {base: 1, max: 1}}")
            val core = MAnimalsCore(plugin, goals = GoalController { _, _ -> }, effects = NoEffects)
            core.onLoad(BuiltinModules.modules(core, root.toPath()) + tamingModule(plugin, core))
            core.onEnable()
            try {
                val world = server.addSimpleWorld("farm")
                val body = world.spawnEntity(world.spawnLocation, EntityType.CAT)
                val player = server.addPlayer()
                val needs = mapOf(NamespacedId.of("hunger") to 30.0)
                val cat =
                    Individual(
                        UUID(0, player.uniqueId.mostSignificantBits xor core.gameTick()),
                        NamespacedId.of("cat"),
                        null,
                        1,
                        emptyMap(),
                        needs = needs,
                        weight = 0.6,
                    )
                val codec = IndividualCodec()
                codec.write(body.persistentDataContainer, cat)
                val binder = core.animals() as AnimalBinder
                binder.bind(body)
                player.inventory.setItemInMainHand(ItemStack(Material.SALMON))
                assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
                assertEquals(player.uniqueId, core.taming()?.owner(cat))
                binder.release(body)
                val saved = checkNotNull(codec.read(body.persistentDataContainer))
                assertEquals(needs, saved.needs)
                assertEquals(cat.weight, saved.weight)
            } finally {
                core.onDisable()
            }
        } finally {
            MockBukkit.unmock()
        }
    }
}

@Tag("R-TAME-02")
class HandFeedingTest {
    private val server =
        MockBukkit.mock(
            object : ServerMock() {
                override fun isOwnedByCurrentRegion(entity: Entity) = true
            },
        )
    private val plugin = MockBukkit.createMockPlugin("MAnimals")
    private val folder = plugin.dataFolder
    private val core = MAnimalsCore(plugin, goals = GoalController { _, _ -> }, effects = NoEffects)
    private val world = server.addSimpleWorld("farm")
    private val player = server.addPlayer()
    private var cards = 0
    private val offers = mutableListOf<Material>()
    private val database = ArrayDeque<() -> Unit>()

    @BeforeEach
    fun start() {
        folder.mkdirs()
        folder.resolve("config.yml").writeText("taming: {feeding: {base: 1, max: 1}, trust: {start: 18}}")
        val species = folder.resolve("species").apply { mkdirs() }
        species.resolve("pony.yml").writeText(
            """
            body: {type: carrier, movement: ground, hitbox: {width: 1, height: 1}}
            taming: [feeding, breaking]
            needs: {hunger: {diet: ['#grain', '#seeds'], favorite: grain}}
            """.trimIndent(),
        )
        val probe =
            object : AnimalModule {
                override val id = NamespacedId.of("probe")

                override fun onInteract(
                    animal: Animal,
                    player: Player,
                    item: ItemStack,
                ): Boolean {
                    offers += item.type
                    return false
                }
            }
        core.onLoad(
            BuiltinModules.modules(core, folder.toPath()) + probe + tamingModule(plugin, core) +
                OwnershipModule(core, plugin, runAsync = database::addLast, isFood = core::isFood) +
                petModule(plugin, core) +
                StorageModule(core, plugin, save = { byteArrayOf(1) }, runAsync = database::addLast) +
                AnimalCard(plugin, core, { cards++ }, { _, _ -> cards++ }, { error(it) }),
        )
        core.onEnable()
        database.removeFirst()() // Finish the owner's join query before attempting to tame.
        player.teleport(world.spawnLocation)
        player.gameMode = GameMode.SURVIVAL
    }

    @AfterEach
    fun stop() {
        try {
            core.onDisable()
        } finally {
            MockBukkit.unmock()
        }
    }

    private fun bind(carrier: Boolean): Entity {
        val body = world.spawnEntity(world.spawnLocation, if (carrier) EntityType.PIG else EntityType.CAT)
        val pdc = body.persistentDataContainer
        if (carrier) pdc.set(NamespacedKey("manimals", "carrier"), PersistentDataType.BOOLEAN, true)
        val species = NamespacedId.of(if (carrier) "pony" else "cat")
        // Roll 0.9245 at tick zero: the cat accepts salmon at 50 satisfaction, but would reject it at 70.
        val id = UUID(if (carrier) 1 else 0, player.uniqueId.mostSignificantBits xor 1L)
        val animal = Individual(id, species, null, 1, emptyMap(), mapOf("docility" to 0.5))
        IndividualCodec().write(pdc, animal)
        (core.animals() as AnimalBinder).bind(body)
        core.control().setNeeds(animal, mapOf(NamespacedId.of("hunger") to 30.0))
        return body
    }

    @Test
    fun `only a confirmed wild bond clears stale ownership on rebind`() {
        val body = bind(false)
        val binder = core.animals() as AnimalBinder
        val cat = checkNotNull(binder.get(body))
        val ownership = checkNotNull(core.ownership())
        val index = checkNotNull(core.ownerIndex())
        player.inventory.setItemInMainHand(ItemStack(Material.SALMON))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        val stale = checkNotNull(index.get(cat.id))
        assertTrue(ownership.release(cat))
        binder.release(body)
        index.put(stale)
        assertEquals(stale, index.get(cat.id))
        binder.bind(body)
        assertNull(index.get(cat.id))
        assertNull(core.taming()?.owner(cat))
    }

    @Test
    fun `store command rejects a stale bond snapshot and accepts a fresh one`() {
        val body = bind(false)
        player.inventory.setItemInMainHand(ItemStack(Material.SALMON, 2))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        val commands = commands(core, server)
        val args = listOf("store", "1")
        assertTrue(commands.animals(player, args).isEmpty())
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        database.removeFirst()()
        assertFalse(body.isDead)
        database.removeFirst()()
        assertTrue(commands.animals(player, args).isEmpty())
        checkNotNull(MockBukkit.getMock()).scheduler.performTicks(1)
        database.removeFirst()()
        assertTrue(body.isDead)
        assertTrue(player.inventory.contains(Material.SADDLE))
        val collection = checkNotNull(core.ownership()).ownedState(player.uniqueId) as OwnerRead.Ready
        assertEquals(OwnerStatus.STORED, collection.list.single().status)
    }

    @Test
    fun `a trusted tame animal without a behavior cannot take pet commands`() {
        val body = bind(true)
        val pony = checkNotNull(core.animals().get(body))
        val taming = checkNotNull(core.taming())
        assertTrue(taming.tame(pony, player.uniqueId, "feeding", 100.0))
        val pet = checkNotNull(core.pet())
        assertTrue(pet.available(pony).isEmpty())
        assertFalse(pet.command(pony, player.uniqueId, "sit"))
    }

    @Test
    fun `only accepted salmon tames the starter cat and a later treat unlocks commands`() {
        val body = bind(false)
        val cat = checkNotNull(core.animals().get(body))
        val taming = checkNotNull(core.taming())
        val pet = checkNotNull(core.pet())
        player.inventory.setItemInMainHand(ItemStack(Material.COD))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertNull(taming.owner(cat))
        assertEquals(50.0, core.control().needs(cat)[NamespacedId.of("hunger")])
        player.inventory.setItemInMainHand(ItemStack(Material.SALMON))
        PlayerInteractEntityEvent(player, body).apply { isCancelled = true }.callEvent()
        assertNull(taming.owner(cat))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertTrue(player.inventory.itemInMainHand.type.isAir)
        assertEquals(70.0, core.control().needs(cat)[NamespacedId.of("hunger")])
        assertEquals(player.uniqueId, taming.owner(cat))
        val owned = checkNotNull(core.ownership()).owned(player.uniqueId)
        assertEquals(cat.id, owned.single().id)
        assertEquals(18.0, taming.trust(cat))
        assertFalse(pet.command(cat, player.uniqueId, "sit"))

        player.inventory.setItemInMainHand(ItemStack(Material.SALMON, 2))
        repeat(2) { PlayerInteractEntityEvent(player, body).callEvent() }
        assertEquals(20.0, taming.trust(cat))
        assertTrue(pet.command(cat, player.uniqueId, "sit"))
        assertTrue(offers.isEmpty())
    }

    @Test
    @Tag("R-TAME-03")
    fun `accepted ordinary food interrupts breaking without a taming roll or trust gain`() {
        val body = bind(true)
        val pony = checkNotNull(core.animals().get(body))
        val taming = checkNotNull(core.taming())

        fun click() = assertFalse(PlayerInteractEntityEvent(player, body).callEvent())

        click()
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT_SEEDS))
        click()
        assertTrue(player.inventory.itemInMainHand.type.isAir)
        assertEquals(50.0, core.control().needs(pony)[NamespacedId.of("hunger")])
        assertEquals(listOf(Material.AIR), offers)
        assertNull(taming.owner(pony))
        repeat(2) { click() }
        assertNull(taming.owner(pony))
        click()
        assertEquals(player.uniqueId, taming.owner(pony))

        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT_SEEDS))
        click()
        assertEquals(18.0, taming.trust(pony))
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT))
        click()
        assertEquals(20.0, taming.trust(pony))
    }

    @Test
    fun `feeding a carrier never offers a tool or empty hand and respects cancellation`() {
        val body = bind(true)
        val pony = checkNotNull(core.animals().get(body))
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT, 2))
        PlayerInteractEntityEvent(player, body).apply { isCancelled = true }.callEvent()
        PlayerInteractAtEntityEvent(player, body, Vector()).callEvent()
        PlayerInteractEntityEvent(player, body, EquipmentSlot.OFF_HAND).callEvent()
        assertEquals(2, player.inventory.itemInMainHand.amount)
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertEquals(1, player.inventory.itemInMainHand.amount)
        assertEquals(player.uniqueId, core.taming()?.owner(pony))
        assertEquals(18.0, core.taming()?.trust(pony))
        assertFalse(PlayerInteractEntityEvent(player, body).callEvent())
        assertTrue(player.inventory.itemInMainHand.type.isAir)
        assertEquals(20.0, core.taming()?.trust(pony))
        assertTrue(offers.isEmpty())
        PlayerInteractEntityEvent(player, body).callEvent()
        assertEquals(listOf(Material.AIR), offers)
    }

    @Test
    fun `sneaking opens the card only for an originally empty hand or spyglass`() {
        player.isSneaking = true
        for (carrier in listOf(false, true)) {
            val body = bind(carrier)
            cards = 0
            player.inventory.setItemInMainHand(ItemStack(if (carrier) Material.WHEAT else Material.SALMON, 2))
            repeat(2) { PlayerInteractEntityEvent(player, body).callEvent() }
            assertTrue(player.inventory.itemInMainHand.type.isAir)
            assertEquals(0, cards)
            PlayerInteractEntityEvent(player, body).callEvent()
            assertEquals(1, cards)
            player.inventory.setItemInMainHand(ItemStack(Material.SPYGLASS))
            PlayerInteractEntityEvent(player, body).callEvent()
            assertEquals(2, cards)
        }
    }
}
