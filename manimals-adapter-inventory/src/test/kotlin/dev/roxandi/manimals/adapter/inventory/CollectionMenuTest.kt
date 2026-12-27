package dev.roxandi.manimals.adapter.inventory

import dev.roxandi.manimals.api.ActorSession
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.AnimalProfile
import dev.roxandi.manimals.api.AnimalProfiles
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompanionEntry
import dev.roxandi.manimals.api.CompanionOutcome
import dev.roxandi.manimals.api.CompanionRead
import dev.roxandi.manimals.api.CompanionResult
import dev.roxandi.manimals.api.CompanionStatus
import dev.roxandi.manimals.api.Companions
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.Homes
import dev.roxandi.manimals.api.Identities
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.OwnerRead
import dev.roxandi.manimals.api.OwnerRecord
import dev.roxandi.manimals.api.OwnerStatus
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.Pet
import dev.roxandi.manimals.api.RecallResult
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.core.registry.CoreRegistries
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.ServerMock
import org.mockbukkit.mockbukkit.entity.CatMock
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.CompletableFuture

private inline fun <reified T> stub(crossinline call: (String) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        call(method.name)
    } as T

class CollectionMenuTest {
    private val server =
        MockBukkit.mock(
            object : ServerMock() {
                override fun isOwnedByCurrentRegion(entity: Entity) = true
            },
        )
    private val plugin = MockBukkit.createMockPlugin()
    private val player = server.addPlayer()
    private val permission = player.addAttachment(plugin)
    private val body = CatMock(server, UUID.randomUUID()).also { server.registerEntity(it) }
    private val later = ArrayDeque<() -> Unit>()
    private val calls = mutableListOf<String>()
    private var allowed = true
    private var manage = true
    private var inCollection = true
    private var region = true
    private var session = true
    private var busy = false
    private var gui = true
    private var orders = setOf("pet", "play")
    private var owner = player.uniqueId
    private val animal =
        object : Animal {
            override val id = body.uniqueId
            override val species = NamespacedId.of("cat")
            override val genes = emptyMap<String, Gene>()
            override val profile = AnimalProfile("companion", setOf("pet", "card", "skins", "cosmetics"))
        }
    private val owned = OwnedAnimal(animal.id, owner, animal.species, "Kit", null, 0.0, 0.0, 0.0, 0)
    private var record = OwnerRecord(owned, OwnerStatus.ACTIVE, 1)
    private val entry =
        CompanionEntry(animal.id, owner, animal.species, "companion", CompanionStatus.ACTIVE, 1, 0, null)
    private var read = CompletableFuture<CompanionRead>()
    private var result = CompletableFuture<CompanionResult>()
    private val pets =
        stub<Companions> {
            when (it) {
                "changing" -> busy
                "managed" -> inCollection
                "activate", "dismiss", "recall" -> result.also { _ -> calls += it }
                else -> error(it)
            }
        }
    private val actor =
        stub<ActorSession> {
            when (it) {
                "getAccount" -> player.uniqueId
                "current" -> session
                "allows" -> allowed
                "companions" -> read
                else -> error(it)
            }
        }
    private val services =
        stub<MAnimals> {
            when (it) {
                "identities" -> {
                    stub<Identities> { actor }
                }

                "companions" -> {
                    pets
                }

                "card" -> {
                    CardSettings(gui = gui)
                }

                "texts" -> {
                    object : Texts {
                        override fun line(
                            key: String,
                            player: org.bukkit.entity.Player?,
                            values: Map<String, String>,
                        ) = key
                    }
                }

                "animals" -> {
                    stub<Animals> { animal }
                }

                "control" -> {
                    stub<AnimalControl> { name -> if (name == "body") body else animal.profile }
                }

                "profiles" -> {
                    stub<AnimalProfiles> { region }
                }

                "ownership" -> {
                    stub<Ownership> { name -> if (name == "can") manage else OwnerRead.Ready(listOf(record)) }
                }

                "taming" -> {
                    stub<Taming> { owner }
                }

                "homes" -> {
                    stub<Homes> { name -> calls.add(name) }
                }

                "pet" -> {
                    stub<Pet> { orders }
                }

                "species" -> {
                    stub<Species> { null }
                }

                "skins", "cosmetics" -> {
                    null
                }

                else -> {
                    error(it)
                }
            }
        }
    private val card = AnimalCard(plugin, services, { it() }, { _, show -> later.add(show) }, { error(it) })
    private val view get() = player.openInventory.topInventory

    @BeforeEach
    fun start() {
        permission.setPermission(MANAGE, true)
        card.onLoad(CoreRegistries {})
        card.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        card.claim = { calls.add("starter") }
        card.order = { _, _, order, current ->
            assertTrue(current())
            calls += order
            "queued"
        }
    }

    @AfterEach
    fun stop() {
        card.onDisable()
        MockBukkit.unmock()
    }

    private fun click(
        slot: Int,
        type: ClickType = ClickType.LEFT,
    ) {
        val event =
            InventoryClickEvent(
                player.openInventory,
                InventoryType.SlotType.CONTAINER,
                slot,
                type,
                InventoryAction.PICKUP_ALL,
            )
        event.callEvent()
        assertTrue(event.isCancelled)
    }

    private fun drain() {
        while (later.isNotEmpty()) later.removeFirst().invoke()
    }

    private fun open(status: CompanionStatus = CompanionStatus.ACTIVE) {
        read = CompletableFuture.completedFuture(CompanionRead.Ready(listOf(entry.copy(status = status))))
        assertTrue(card.openCollection(player))
        drain()
        click(0)
        drain()
    }

    @Test
    fun `disable closes the collection but leaves an unrelated chest open`() {
        val other = server.addPlayer()
        val chest = server.createInventory(null, 36)
        other.openInventory(chest)
        permission.setPermission("manimals.starter", true)
        read.complete(CompanionRead.Ready(emptyList()))
        assertTrue(card.openCollection(player))
        drain()
        assertEquals(Material.CAT_SPAWN_EGG, view.getItem(31)?.type)

        card.onDisable()

        assertEquals(InventoryType.CRAFTING, player.openInventory.type)
        assertEquals(chest, other.openInventory.topInventory)
    }

    @Test
    fun `loading failed retry empty and claim are distinct`() {
        gui = false
        assertFalse(card.openCollection(player))
        gui = true
        permission.setPermission(MANAGE, false)
        assertFalse(card.openCollection(player))
        permission.setPermission(MANAGE, true)
        permission.setPermission("manimals.starter", true)
        assertTrue(card.openCollection(player))
        assertEquals(Material.CLOCK, view.getItem(13)?.type)
        read.complete(CompanionRead.Unavailable)
        drain()
        assertEquals(Material.BARRIER, view.getItem(13)?.type)
        read = CompletableFuture.completedFuture(CompanionRead.Ready(emptyList()))
        click(13)
        drain()
        assertEquals(Material.PAPER, view.getItem(13)?.type)
        click(31, ClickType.SHIFT_LEFT)
        click(31)
        click(31)
        drain()
        assertEquals(listOf("starter"), calls)
    }

    @Test
    fun `page actions recheck the session and closed views drop reads`() {
        assertTrue(card.openCollection(player))
        val closed = view
        player.closeInventory()
        read.complete(CompanionRead.Ready(List(28) { entry.copy(species = NamespacedId.of("cow")) }))
        drain()
        assertNull(closed.getItem(0))
        assertTrue(card.openCollection(player))
        drain()
        click(35)
        drain()
        assertEquals(Material.NAME_TAG, view.getItem(0)?.type)
        assertNull(view.getItem(1))
        allowed = false
        click(27)
        drain()
        assertEquals(Material.BARRIER, view.getItem(0)?.type)
        click(0)
        session = false
        drain()
        assertEquals(InventoryType.CRAFTING, player.openInventory.type)
    }

    @Test
    fun `active and at home offer the same guarded controls`() {
        open(CompanionStatus.AT_HOME)
        for (slot in listOf(11, 12, 18, 19, 13)) {
            click(slot)
            drain()
        }
        assertEquals(listOf("set", "clear", "pet", "play"), calls)
        assertEquals("animals.sethome", player.nextMessage())
        assertEquals("animals.unsethome", player.nextMessage())
        assertEquals("queued", player.nextMessage())
        assertEquals("queued", player.nextMessage())
        assertEquals("collection.rename", player.nextMessage())
        open()
        click(14)
        drain()
        click(28)
        drain()
        assertEquals(Material.CHEST, view.getItem(16)?.type)
        click(27)
        drain()
        assertEquals(Material.NAME_TAG, view.getItem(0)?.type)
    }

    @Test
    fun `claim checks permission at click and a final order reply belongs to its page`() {
        permission.setPermission("manimals.starter", true)
        read.complete(CompanionRead.Ready(emptyList()))
        assertTrue(card.openCollection(player))
        drain()
        permission.setPermission("manimals.starter", false)
        click(31)
        permission.setPermission("manimals.starter", true)
        drain()
        assertTrue(calls.isEmpty())
        open()
        lateinit var deliver: () -> Boolean
        card.order = { _, _, _, current ->
            deliver = current
            "queued"
        }
        click(18)
        drain()
        assertTrue(deliver())
        val first = deliver
        orders = emptySet()
        click(19)
        drain()
        assertNull(view.getItem(19))
        assertTrue(first())
        click(27)
        drain()
        assertFalse(first())
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `direct appearance changes recheck management region and permission for any named profile`(managed: Boolean) {
        inCollection = managed
        val data =
            CardData(
                "Kit",
                emptyMap(),
                body.uniqueId,
                animal.profile,
                animal.id,
                owner = owner,
                revision = 1,
                actor = actor,
            )
        for (capability in listOf("skins", "cosmetics")) {
            manage = false
            assertNull(data.target(services, player, capability))
            manage = true
            region = false
            assertNull(data.target(services, player, capability))
            region = true
            permission.setPermission(MANAGE, false)
            assertNull(data.target(services, player, capability))
            permission.setPermission(MANAGE, true)
            assertEquals(animal, data.target(services, player, capability))
        }
    }

    @Test
    fun `the appearance card retains the original entry revision and region checks`() {
        open()
        click(14)
        drain()
        click(28)
        region = false
        drain()
        assertEquals(Material.NAME_TAG, view.getItem(28)?.type)
        region = true
        open()
        click(14)
        drain()
        click(28)
        allowed = false
        drain()
        assertEquals(Material.NAME_TAG, view.getItem(28)?.type)
    }

    @Test
    fun `pending and missing bodies cannot be restored and stale actions cannot commit`() {
        for (status in listOf(CompanionStatus.PENDING, CompanionStatus.UNKNOWN, CompanionStatus.UNLOADED)) {
            open(status)
            assertNull(view.getItem(13))
            assertNull(view.getItem(16))
        }
        open()
        click(16)
        record = record.copy(revision = 2)
        drain()
        open()
        region = false
        click(10)
        drain()
        open()
        assertEquals(Material.BARRIER, view.getItem(13)?.type)
        region = true
        open()
        owner = UUID.randomUUID()
        click(18)
        drain()
        open(CompanionStatus.DISMISSED)
        busy = true
        click(13)
        drain()
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `operation reports distinguish storage visual and recall failures`() {
        open(CompanionStatus.DISMISSED)
        click(13)
        drain()
        assertEquals(Material.CLOCK, view.getItem(13)?.type)
        result.complete(CompanionResult(CompanionOutcome.UNAVAILABLE, animal.id))
        drain()
        assertEquals("pets.unavailable", player.nextMessage())
        assertEquals("collection.visuals", player.nextMessage())
        for (reason in listOf(RecallResult.FAILED, RecallResult.LOW_TRUST, RecallResult.RECALLED)) {
            open()
            result = CompletableFuture.completedFuture(CompanionResult(CompanionOutcome.OK, animal.id, reason))
            click(10)
            drain()
        }
        assertEquals("animals.callFailed", player.nextMessage())
        assertEquals("animals.recall.low_trust", player.nextMessage())
        assertEquals("pets.ok", player.nextMessage())
        open()
        result = CompletableFuture.failedFuture(IllegalStateException())
        click(16)
        drain()
        assertEquals("animals.unavailable", player.nextMessage())
        assertEquals(listOf("activate", "recall", "recall", "recall", "dismiss"), calls)
    }
}
