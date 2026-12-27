package dev.roxandi.manimals.adapter.inventory

import dev.roxandi.manimals.api.AccessGroupProvider
import dev.roxandi.manimals.api.Animal
import dev.roxandi.manimals.api.AnimalControl
import dev.roxandi.manimals.api.Animals
import dev.roxandi.manimals.api.BodySpec
import dev.roxandi.manimals.api.CardSettings
import dev.roxandi.manimals.api.CompiledSpecies
import dev.roxandi.manimals.api.ContentSnapshot
import dev.roxandi.manimals.api.Cosmetic
import dev.roxandi.manimals.api.CosmeticSlotSpec
import dev.roxandi.manimals.api.Cosmetics
import dev.roxandi.manimals.api.Gene
import dev.roxandi.manimals.api.GeneSpec
import dev.roxandi.manimals.api.GuiTab
import dev.roxandi.manimals.api.JournalEntry
import dev.roxandi.manimals.api.JournalKind
import dev.roxandi.manimals.api.MAnimals
import dev.roxandi.manimals.api.MovementClass
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.OwnedAnimal
import dev.roxandi.manimals.api.Ownership
import dev.roxandi.manimals.api.Parents
import dev.roxandi.manimals.api.Pedigree
import dev.roxandi.manimals.api.SkinProvider
import dev.roxandi.manimals.api.Skins
import dev.roxandi.manimals.api.Species
import dev.roxandi.manimals.api.Taming
import dev.roxandi.manimals.api.Texts
import dev.roxandi.manimals.core.db.Database
import dev.roxandi.manimals.core.db.DatabaseSettings
import dev.roxandi.manimals.core.db.SqlPedigree
import dev.roxandi.manimals.core.registry.CoreRegistries
import org.bukkit.Material
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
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
import org.mockbukkit.mockbukkit.ServerMock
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
        val layouts = loadMenus(folder)
        assertEquals(
            "open:card/skins",
            layouts
                .getValue(HOME)
                .buttons
                .getValue(32)
                .action,
        )
        assertEquals("skins", layouts.getValue("card/skins").section)
        assertEquals(
            "cosmetics",
            loadMenus(folder)
                .getValue(HOME)
                .buttons
                .getValue(30)
                .action,
        )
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
    fun `legacy UUID cards accept the default unversioned observation and recheck the live owner`() {
        val server = MockBukkit.mock()
        val player = server.addPlayer()
        val body = server.addPlayer()
        player.isSneaking = true
        val bond = LegacyBond(body.uniqueId, player.uniqueId)
        val services = CardServices(bond = bond)
        val later = ArrayDeque<() -> Unit>()
        val card = AnimalCard(MockBukkit.createMockPlugin(), services, { it() }, { _, show -> later.add(show) }, {})
        card.onLoad(CoreRegistries {})
        card.clicked(PlayerInteractEntityEvent(player, body))
        assertEquals(1, later.size)
        later.removeFirst().invoke()
        assertTrue(generateSequence(player::nextMessage).toList().isNotEmpty())
        card.clicked(PlayerInteractEntityEvent(player, body))
        bond.owner = UUID.randomUUID()
        later.removeFirst().invoke()
        assertNull(player.nextMessage())
    }

    @Test
    fun `delayed chat discards revoked diagnoses breeder access and private tabs`() {
        val server = MockBukkit.mock()
        val plugin = MockBukkit.createMockPlugin()
        val player = server.addPlayer()
        val animal = server.addPlayer()
        player.isSneaking = true
        val later = ArrayDeque<() -> Unit>()
        val tabs = CoreRegistries {}
        tabs.guiTabs.register(
            object : GuiTab {
                override val id = NamespacedId.of("private")
                override val slot = 1
                override val permission = "test.private"
                override val icon = "minecraft:book"
                override val title = "confidential"
                override val lines = emptyList<String>()

                override fun values(animal: Animal) = emptyMap<String, String>()
            },
        )
        checkNotNull(Database.open(DatabaseSettings(), folder.toPath())).use { db ->
            val pedigree = SqlPedigree(db)
            pedigree.note(animal.uniqueId, 1, JournalKind.DISEASE, "influenza")
            val services = CardServices(pedigree)
            val card = AnimalCard(plugin, services, { it() }, { _, show -> later.add(show) }, { error(it) })
            card.onLoad(tabs)
            val permissions = player.addAttachment(plugin)
            val required = listOf("manimals.vet", "manimals.card.breeder", "test.private")
            required.forEach { permissions.setPermission(it, true) }

            fun chat(revoke: String? = null): String {
                card.clicked(PlayerInteractEntityEvent(player, animal))
                if (revoke != null) permissions.setPermission(revoke, false)
                later.removeFirst().invoke()
                if (revoke != null) permissions.setPermission(revoke, true)
                return generateSequence(player::nextMessage).joinToString("\n")
            }
            val full = chat()
            assertTrue("influenza" in full && "0.31" in full && "confidential" in full)
            assertEquals(emptyList<String>(), required.filter { chat(it).isNotEmpty() })
        }
    }

    @Test
    fun `chat uses the same gene visibility for empty hand, breeder, and spyglass`() {
        val server = MockBukkit.mock()
        val plugin = MockBukkit.createMockPlugin()
        val player = server.addPlayer()
        player.isSneaking = true
        val standIn = server.addPlayer()
        val services = CardServices(equipment = CardCosmetics())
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
        val first = messages()
        assertTrue("gene.unknown" in first)
        assertTrue("Translated horse" in first)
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
        server.pluginManager.registerEvents(
            object : Listener {
                @EventHandler(priority = EventPriority.HIGH)
                fun feed(click: PlayerInteractEntityEvent) {
                    click.player.inventory.setItemInMainHand(ItemStack(Material.AIR))
                    click.isCancelled = true
                }
            },
            plugin,
        )
        assertFalse(PlayerInteractEntityEvent(player, standIn).callEvent())
        assertTrue(player.inventory.itemInMainHand.type.isAir)
        assertNull(player.nextMessage())
        services.settings = CardSettings(gui = false)
        player.inventory.setItemInMainHand(ItemStack(Material.AIR))
        card.clicked(event)
        assertNull(player.nextMessage())
        card.onDisable()
    }

    @Test
    fun `skin clicks use the selected id only while the animal remains local`() {
        val server =
            MockBukkit.mock(
                object : ServerMock() {
                    var local = true

                    override fun isOwnedByCurrentRegion(entity: Entity) = local
                },
            )
        val player = server.addPlayer()
        val animal = server.addPlayer()
        val later = ArrayDeque<() -> Unit>()
        val skins = CardSkins()
        val services = CardServices(settings = CardSettings(), wardrobe = skins)
        val card = AnimalCard(MockBukkit.createMockPlugin(), services, { it() }, { _, show -> later.add(show) }, {})
        card.onLoad(CoreRegistries {})
        card.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        try {
            player.isSneaking = true
            card.clicked(PlayerInteractEntityEvent(player, animal))
            later.removeFirst().invoke()
            click(player, 32)
            later.removeFirst().invoke()
            click(player, 1)
            server.local = false
            later.removeFirst().invoke()
            assertNull(skins.selected)
            click(player, 1)
            server.local = true
            while (later.isNotEmpty()) later.removeFirst().invoke()
            assertNull(skins.selected)
            click(player, 1)
            later.removeFirst().invoke()
            assertEquals("pinto", skins.selected)
        } finally {
            card.onDisable()
        }
    }

    @Test
    fun `equipment uses the live cursor and refuses transfers after a region change`() {
        val server =
            MockBukkit.mock(
                object : ServerMock() {
                    var local = true

                    override fun isOwnedByCurrentRegion(entity: Entity) = local
                },
            )
        val player = server.addPlayer()
        val animal = server.addPlayer()
        val later = ArrayDeque<() -> Unit>()
        val items = CardCosmetics()
        val services = CardServices(settings = CardSettings(), equipment = items)
        val card = AnimalCard(MockBukkit.createMockPlugin(), services, { it() }, { _, show -> later.add(show) }, {})
        card.onLoad(CoreRegistries {})
        card.onEnable(
            object : ContentSnapshot {
                override val revision = 1L
            },
        )
        try {
            player.isSneaking = true
            card.clicked(PlayerInteractEntityEvent(player, animal))
            later.removeFirst().invoke()
            click(player, 30)
            later.removeFirst().invoke()
            val menu = player.openInventory.topInventory
            assertEquals(Material.GRAY_STAINED_GLASS_PANE, menu.getItem(0)?.type)
            player.setItemOnCursor(ItemStack(Material.SADDLE, 2))
            click(player, 0)
            player.setItemOnCursor(ItemStack(Material.DIRT))
            later.removeFirst().invoke()
            assertFalse(items.wearing)
            click(player, 0)
            later.removeFirst().invoke()
            assertFalse(items.wearing)
            player.setItemOnCursor(ItemStack(Material.SADDLE, 2))
            click(player, 0)
            later.removeFirst().invoke()
            assertEquals(1, player.itemOnCursor.amount)
            assertEquals(Material.SADDLE, menu.getItem(0)?.type)
            player.setItemOnCursor(ItemStack(Material.AIR))
            click(player, 0)
            server.local = false
            later.removeFirst().invoke()
            assertTrue(items.wearing)
            click(player, 0)
            server.local = true
            while (later.isNotEmpty()) later.removeFirst().invoke()
            assertTrue(items.wearing)
            click(player, 0)
            later.removeFirst().invoke()
            assertFalse(items.wearing)
        } finally {
            card.onDisable()
        }
        assertEquals(InventoryType.CRAFTING, player.openInventory.type)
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
                val permission = player.addAttachment(plugin, "manimals.vet", true)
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
                click(player, 31)
                permission.setPermission("manimals.vet", false)
                later.removeFirst().invoke()
                assertEquals(InventoryType.CRAFTING, player.openInventory.type)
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

private class CardCosmetics : Cosmetics {
    var wearing = false
    private val saddle = Cosmetic("saddle", emptyMap(), "back", emptyMap(), emptyMap(), false, null)

    override fun catalog() = mapOf("saddle" to saddle)

    override fun worn(animal: Animal) = if (wearing) mapOf("back" to listOf("saddle")) else emptyMap()

    override fun enabled(animal: Animal) = emptySet<String>()

    override fun of(item: ItemStack) = saddle.takeIf { item.type == Material.SADDLE }

    override fun check(
        animal: Animal,
        item: ItemStack,
    ) = null

    override fun equip(
        animal: Animal,
        player: Player,
        item: ItemStack,
    ): String? {
        if (wearing) return "full"
        item.amount--
        wearing = true
        return null
    }

    override fun unequip(
        animal: Animal,
        player: Player,
        slot: String,
    ): Boolean {
        wearing = false
        return true
    }
}

private class CardSkins : Skins {
    var selected: String? = null

    override fun available(
        animal: Animal,
        player: Player,
    ) = setOf("pinto")

    override fun set(
        animal: Animal,
        player: Player,
        skin: String?,
    ): String? {
        selected = skin
        return null
    }

    override fun grant(
        player: Player,
        species: NamespacedId,
        skin: String,
    ) = false

    override fun grant(
        animal: Animal,
        skin: String,
    ) = false

    override fun addProvider(provider: SkinProvider) = Unit
}

private class LegacyBond(
    val id: UUID,
    var owner: UUID,
) : Ownership,
    Taming {
    override fun owner(animal: Animal) = owner

    override fun owned(player: UUID) =
        listOf(OwnedAnimal(id, owner, NamespacedId.of("horse"), null, null, 0.0, 0.0, 0.0, 1))
            .filter { it.owner == player }

    override fun can(
        animal: Animal,
        player: UUID,
        right: String,
    ) = error("unused")

    override fun access(animal: Animal) = error("unused")

    override fun grant(
        animal: Animal,
        player: UUID,
        rights: Set<String>,
    ) = error("unused")

    override fun revoke(
        animal: Animal,
        player: UUID,
    ) = error("unused")

    override fun release(animal: Animal) = error("unused")

    override fun rename(
        animal: Animal,
        name: String?,
    ) = error("unused")

    override fun limit(player: Player) = error("unused")

    override fun addGroups(provider: AccessGroupProvider) = error("unused")

    override fun summon(
        animal: UUID,
        player: Player,
        done: (Boolean) -> Unit,
    ) = error("unused")

    override fun trust(animal: Animal) = error("unused")

    override fun tame(
        animal: Animal,
        player: UUID,
        method: String,
        trust: Double,
    ) = error("unused")

    override fun capture(
        animal: Animal,
        player: Player,
        base: Double,
        healthShare: Double,
    ) = error("unused")

    override fun addTrust(
        animal: Animal,
        delta: Double,
        reason: String,
    ) = error("unused")

    override fun abandon(
        animal: Animal,
        reason: String,
    ) = error("unused")
}

private class CardServices(
    private val pedigree: Pedigree? = null,
    var settings: CardSettings = CardSettings(gui = false, chat = true),
    private val equipment: Cosmetics? = null,
    private val wardrobe: Skins? = null,
    private val bond: LegacyBond? = null,
) : MAnimals {
    override fun ownership() = bond

    override fun taming() = bond

    override fun skins() = wardrobe

    override fun cosmetics() = equipment

    override fun animals(): Animals =
        object : Animals {
            override fun loaded(id: UUID): Animal? = bond?.takeIf { it.id == id }?.let { horse(id) }

            override fun get(entity: Entity): Animal = horse(entity.uniqueId)

            private fun horse(uuid: UUID): Animal =
                object : Animal {
                    override val id: UUID = uuid
                    override val species: NamespacedId = NamespacedId.of("horse")
                    override val genes: Map<String, Gene> = mapOf("speed" to Gene.Number(0.31))
                }
        }

    override fun species(): Species =
        object : Species {
            override fun get(id: NamespacedId) =
                equipment?.let {
                    CompiledSpecies(
                        id,
                        "species.horse.name",
                        BodySpec.Carrier(1.0, 1.0),
                        MovementClass.GROUND,
                        emptyList(),
                        emptyList(),
                        emptyMap(),
                        emptyMap(),
                        emptySet(),
                        emptyMap(),
                        emptyMap(),
                        breeds = emptyMap(),
                        cosmeticSlots = mapOf("back" to CosmeticSlotSpec(1, emptyList(), 1)),
                        maxAttached = null,
                        removedGoals = emptySet(),
                    )
                }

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
            ): String =
                when (key) {
                    "species.horse.name" -> "Translated horse"
                    "gui.card.chat" -> values.getValue("name")
                    "gui.card.journal.disease" -> values.getValue("detail")
                    else -> "$key ${values["value"].orEmpty()}"
                }
        }

    override fun card(): CardSettings = settings

    override fun pedigree(): Pedigree? = pedigree
}
