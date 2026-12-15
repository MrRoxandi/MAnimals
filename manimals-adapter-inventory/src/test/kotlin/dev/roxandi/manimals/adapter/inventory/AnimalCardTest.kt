package dev.roxandi.manimals.adapter.inventory

import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.JournalEntry
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Parents
import dev.roxandi.manimals.api.Pedigree
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.core.db.Database
import dev.roxandi.manimals.core.db.DatabaseSettings
import dev.roxandi.manimals.core.db.SqlPedigree
import dev.roxandi.manimals.core.registry.CoreRegistries
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.entity.PlayerMock
import java.io.File
import java.util.UUID

class AnimalCardTest {
    @TempDir
    lateinit var folder: File

    @AfterEach
    fun stop() {
        if (MockBukkit.isMocked()) MockBukkit.unmock()
    }

    @Test
    fun `only qualified viewers get the exact genes`() {
        val genes = mapOf("speed" to Gene.Number(0.31), "color" to Gene.Alleles("B", "W"))
        val specs =
            mapOf(
                "speed" to GeneSpec.Range(0.18, 0.34, 0.0, false),
                "color" to GeneSpec.Alleles(listOf("W", "B")),
            )
        val public = geneLines(genes, specs, emptySet(), false)
        assertEquals(listOf("W", "high"), public.map { it.values.getValue("value") })
        val breeder = geneLines(genes, specs, setOf("frost_hooves"), true)
        assertEquals(listOf("B / W", "0.31"), breeder.take(2).map { it.values.getValue("value") })
        assertEquals("frost_hooves", breeder.last().values.getValue("id"))
    }

    @Test
    fun `tree visits exactly three generations and keeps parent positions`() {
        val ids = (0L..4L).map { UUID(0, it) }
        val tree = ids.zipWithNext().associate { (child, parent) -> child to Parents(parent, null) }
        val lines = pedigreeLines(ids.first(), tree)
        assertEquals(ids.drop(1).take(3).map(UUID::toString), lines.map { it.values.getValue("id") })
        assertEquals(listOf("1", "2", "3"), lines.map { it.values.getValue("generation") })
    }

    @Test
    fun `layouts reject collisions between data and navigation`() {
        assertThrows(IllegalArgumentException::class.java) {
            readMenu(
                "test.yml",
                """
                title: Card
                rows: 1
                data-slots: [0]
                buttons: {0: {item: BOOK, title: Back, action: close}}
                """.trimIndent(),
            )
        }
    }

    @Test
    fun `layout preserves data slot order and MiniMessage glyphs`() {
        val menu =
            readMenu(
                "test.yml",
                """
                title: "<font:nexo:default>\uE001</font>"
                rows: 2
                data-slots: [3, 1]
                buttons: {17: {item: BARRIER, title: Close, action: close}}
                """.trimIndent(),
            )
        assertEquals("<font:nexo:default>\uE001</font>", menu.title)
        assertEquals(listOf(3, 1), menu.slots)
        assertEquals("close", menu.buttons.getValue(17).action)
    }

    @Test
    fun `built in menus are copied once and nested menus can be loaded on reload`() {
        assertEquals(4, loadMenus(folder).size)
        val menus = folder.resolve("menus")
        val index = menus.resolve("card/index.yml")
        index.writeText("title: Edited\nrows: 1\nbuttons: {0: {item: BOOK, title: Extra, action: 'open:custom/extra'}}")
        assertThrows(IllegalArgumentException::class.java) { loadMenus(folder) }
        val extra = menus.resolve("custom/extra.yml")
        extra.parentFile.mkdirs()
        extra.writeText("title: Extra\nrows: 1")
        assertEquals("Edited", loadMenus(folder).getValue(HOME).title)
        assertEquals("Extra", loadMenus(folder).getValue("custom/extra").title)
    }

    @Test
    fun `journal shows recent entries first and keeps details as plain text data`() {
        val entries = listOf(JournalEntry(1, JournalKind.BIRTH, "born"), JournalEntry(2, JournalKind.DISEASE, "<red>"))
        val lines = journalLines(entries, diagnoses = true)
        assertEquals(listOf("gui.card.journal.disease", "gui.card.journal.birth"), lines.map(CardLine::key))
        assertEquals("<red>", lines.first().values.getValue("detail"))
        assertEquals("—", journalLines(entries, diagnoses = false).first().values.getValue("detail"))
    }

    @Test
    fun `chat uses the same gene visibility for empty hand, breeder, and spyglass`() {
        val server = MockBukkit.mock()
        val plugin = MockBukkit.createMockPlugin()
        val player = server.addPlayer()
        player.isSneaking = true
        val standIn = server.addPlayer()
        val services = CardServices()
        val card = AnimalCard(plugin, services, { it() }, { _, show -> show() }, { error(it) })
        card.onLoad(CoreRegistries {})
        card.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        val event = PlayerInteractEntityEvent(player, standIn)

        fun messages(): String = generateSequence(player::nextMessage).joinToString("\n")

        card.clicked(event)
        assertTrue("gene.unknown" in messages())
        player.inventory.setItemInMainHand(ItemStack(Material.SPYGLASS))
        card.clicked(event)
        assertTrue("0.31" in messages())
        player.inventory.setItemInMainHand(ItemStack(Material.AIR))
        player.addAttachment(plugin, "manimals.card.breeder", true)
        card.clicked(event)
        assertTrue("0.31" in messages())

        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT))
        card.clicked(event)
        assertNull(player.nextMessage())
        assertFalse(event.isCancelled)
        services.settings = CardSettings(gui = false)
        player.inventory.setItemInMainHand(ItemStack(Material.AIR))
        card.clicked(event)
        assertNull(player.nextMessage())
        card.onDisable()
    }

    @Test
    fun `inventory opens the configured pedigree page with records from SQLite`() {
        val server = MockBukkit.mock()
        val plugin = MockBukkit.createMockPlugin()
        val player = server.addPlayer()
        val animal = server.addPlayer()
        player.isSneaking = true
        val later = ArrayDeque<() -> Unit>()
        val database = checkNotNull(Database.open(DatabaseSettings(), folder.toPath()))
        database.use {
            val pedigree = SqlPedigree(it)
            val species = NamespacedId.of("horse")
            val parent = UUID(0, 1)
            val grandparent = UUID(0, 2)
            pedigree.birth(parent, grandparent, null, species, null, 1)
            pedigree.birth(animal.uniqueId, parent, null, species, null, 2)
            val card =
                AnimalCard(plugin, CardServices(pedigree, CardSettings()), { work -> work() }, { _, show ->
                    later.addLast(show)
                }, { error(it) })
            card.onLoad(CoreRegistries {})
            val snapshot =
                object : ContentSnapshot {
                    override val revision = 1L
                }
            card.onEnable(snapshot)
            try {
                card.clicked(PlayerInteractEntityEvent(player, animal))
                later.removeFirst().invoke()
                assertEquals(36, player.openInventory.topInventory.size)
                assertEquals(
                    Material.OAK_SAPLING,
                    player.openInventory.topInventory
                        .getItem(31)
                        ?.type,
                )
                click(player, 31)
                later.removeFirst().invoke()
                val inventory = player.openInventory.topInventory
                assertEquals(27, inventory.size)
                assertEquals(Material.MAP, inventory.getItem(0)?.type)
                assertEquals(Material.MAP, inventory.getItem(1)?.type)
                assertNull(inventory.getItem(2))
                click(player, 22)
                later.removeFirst().invoke()
                assertEquals(36, player.openInventory.topInventory.size)
            } finally {
                card.onDisable()
            }
        }
    }

    private fun click(
        player: PlayerMock,
        slot: Int,
    ) {
        val event =
            InventoryClickEvent(
                player.openInventory,
                InventoryType.SlotType.CONTAINER,
                slot,
                ClickType.LEFT,
                InventoryAction.PICKUP_ALL,
            )
        player.server.pluginManager.callEvent(event)
        assertTrue(event.isCancelled)
    }
}

private class CardServices(
    private val pedigree: Pedigree? = null,
    var settings: CardSettings = CardSettings(gui = false, chat = true),
) : MAnimals {
    override fun animals(): Animals =
        object : Animals {
            override fun get(entity: Entity): Animal =
                object : Animal {
                    override val id: UUID = entity.uniqueId
                    override val species: NamespacedId = NamespacedId.of("horse")
                    override val genes: Map<String, Gene> = mapOf("speed" to Gene.Number(0.31))
                }
        }

    override fun species(): Species =
        object : Species {
            override fun get(id: NamespacedId) = null

            override fun all() = emptyList<dev.roxandi.manimals.api.CompiledSpecies>()
        }

    override fun spawner() = error("not needed")

    override fun modules() = error("not needed")

    override fun control(): AnimalControl = error("not needed")

    override fun texts(): Texts =
        object : Texts {
            override fun line(
                key: String,
                player: Player?,
                values: Map<String, String>,
            ): String = "$key ${values["value"].orEmpty()}"
        }

    override fun card(): CardSettings = settings

    override fun pedigree(): Pedigree? = pedigree
}
