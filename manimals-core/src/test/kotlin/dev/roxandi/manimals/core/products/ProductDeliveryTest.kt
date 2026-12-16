package dev.roxandi.manimals.core.products

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.StationType
import dev.roxandi.manimals.api.StationUse
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.core.behavior.BehaviorRig
import dev.roxandi.manimals.core.behavior.horse
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Item
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private const val IDLE =
    """
    regions:
      activity:
        initial: idle
        states:
          idle: {}
    """

private const val PRODUCTS = """
products:
  milk: { item: minecraft:milk_bucket, tool: minecraft:bucket, cooldown: 5s, consume_tool: true }
  egg: { item: minecraft:egg, every: 1gd, station: nest }
"""

private const val MIXED = """
products:
  egg: { item: craftengine:farm:egg, every: 1gd }
  milk: { item: minecraft:milk_bucket, tool: minecraft:bucket }
"""

private val DATA =
    mapOf(
        "v" to "1",
        "product" to "milk",
        "species" to "manimals:cow",
        "quality" to "4",
        "farm" to "world",
    )

/** R-PRD-03 and R-PRD-04 in the core: the `products:` section, the items with the data, the clicks of a tool. */
class ProductDeliveryTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun open(): BehaviorRig {
        val rig =
            BehaviorRig(
                mutableMapOf("species/cow.yml" to horse(IDLE, PRODUCTS)),
                """
                stations:
                  blocks: { minecraft:hay_block: nest }
                """,
            ).also { this.rig = it }
        val report = rig.load()
        assertTrue(!report.failed, report.diagnostics.toString())
        return rig
    }

    private fun quality(stack: ItemStack): Int? =
        stack.itemMeta?.persistentDataContainer?.get(NamespacedKey("manimals", "quality"), PersistentDataType.INTEGER)

    @Test
    @Tag("R-PRD-03")
    fun `the products of a species compile with their timer, tool and cooldown`() {
        val products = open().compiled("cow").products

        val milk = checkNotNull(products["milk"])
        assertEquals(ItemRef("minecraft", "milk_bucket"), milk.item)
        assertEquals("minecraft:bucket", milk.tool)
        assertEquals(100L, milk.cooldown)
        assertTrue(milk.consumeTool)
        val egg = checkNotNull(products["egg"])
        assertEquals(24_000L, egg.every)
        assertEquals("nest", egg.station)
    }

    @Test
    @Tag("R-PRD-04")
    @Suppress("DEPRECATION")
    fun `a timer product lands at the nest with the data of the animal`() {
        val rig = open()
        rig.registries.stations.register(
            object : StationType {
                override val id: NamespacedId = NamespacedId.of("nest")
                override val use: StationUse = StationUse.NONE
            },
        )
        val nest = rig.world.getBlockAt(6, 5, 0).apply { type = Material.HAY_BLOCK }
        rig.stations.placed(nest)
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        val egg = checkNotNull(rig.compiled("cow").products["egg"])

        rig.control().produce(animal, egg, DATA)

        val dropped =
            rig.world.entities
                .filterIsInstance<Item>()
                .single()
        assertEquals(Material.EGG, dropped.itemStack.type)
        assertEquals(4, quality(dropped.itemStack))
        assertEquals(
            "manimals:cow",
            dropped.itemStack.itemMeta
                ?.persistentDataContainer
                ?.get(NamespacedKey("manimals", "species"), PersistentDataType.STRING),
        )
        assertEquals(6.5, dropped.location.x, 1.0)
        assertEquals(rig.world.name, rig.control().farm(animal))
    }

    @Test
    @Tag("R-PRD-03")
    fun `a bucket on a cow gives a milk bucket with the quality and takes the bucket`() {
        val rig = open()
        val body = rig.spawn("cow")
        val milk = checkNotNull(rig.compiled("cow").products["milk"])
        rig.offer = { animal, player, _ ->
            rig.control().produce(animal, milk, DATA, player)
            true
        }
        val player = rig.mock.addPlayer()
        player.inventory.setItemInMainHand(ItemStack(Material.BUCKET))
        val event = PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND)

        rig.mock.pluginManager.callEvent(event)

        assertTrue(event.isCancelled)
        assertEquals(0, player.inventory.all(Material.BUCKET).size)
        val given =
            player.inventory
                .all(Material.MILK_BUCKET)
                .values
                .single()
        assertEquals(4, quality(given))
    }

    @Test
    @Tag("R-PRD-03")
    fun `a click that no module takes is left to the game`() {
        val rig = open()
        val body = rig.spawn("cow")
        val player = rig.mock.addPlayer()
        player.inventory.setItemInMainHand(ItemStack(Material.SHEARS))
        val event = PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND)

        rig.mock.pluginManager.callEvent(event)

        assertFalse(event.isCancelled)
        assertEquals(1, player.inventory.all(Material.SHEARS).size)
    }

    @Test
    @Tag("R-PRD-04")
    fun `a product without a station or an item lands at the animal, and a full hand gives to the ground`() {
        val rig = open()
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        val milk = checkNotNull(rig.compiled("cow").products["milk"])
        val bunch = milk.copy(amount = 2..3, consumeTool = true, station = "nest")
        val missing = milk.copy(item = ItemRef("craftengine", "milk"))

        rig.control().produce(animal, bunch, DATA)
        rig.control().produce(animal, missing, DATA)

        val dropped =
            rig.world.entities
                .filterIsInstance<Item>()
                .single()
        assertTrue(dropped.itemStack.amount in 2..3)

        val player = rig.mock.addPlayer()
        player.gameMode = org.bukkit.GameMode.CREATIVE
        player.inventory.setItemInMainHand(ItemStack(Material.BUCKET, 2))
        player.inventory.contents.indices.forEach {
            if (it !=
                player.inventory.heldItemSlot
            ) {
                player.inventory.setItem(it, ItemStack(Material.STONE))
            }
        }

        rig.control().produce(animal, bunch, DATA, player)

        assertEquals(2, player.inventory.itemInMainHand.amount, "a creative player keeps the tool")
        assertEquals(
            2,
            rig.world.entities
                .filterIsInstance<Item>()
                .size,
            "the items that do not fit land on the ground",
        )
    }

    @Test
    @Tag("R-CFG-11")
    fun `the products of a species survive a missing bridge without the rule that names it`() {
        val rig =
            BehaviorRig(
                mutableMapOf(
                    "species/cow.yml" to
                        horse(IDLE, MIXED),
                ),
            ).also { this.rig = it }
        rig.load()

        assertEquals(setOf("milk"), rig.compiled("cow").products.keys)
    }

    @Test
    @Tag("R-PRD-03")
    fun `the empty main hand reaches modules unless an earlier listener consumed the click`() {
        val rig = open()
        val body = rig.spawn("cow")
        val vanilla = rig.world.spawnEntity(body.location, org.bukkit.entity.EntityType.PIG)
        val offered = mutableListOf<ItemStack>()
        rig.offer = { _, _, item ->
            offered += item
            item.type.isAir
        }
        val player = rig.mock.addPlayer()
        player.inventory.setItemInMainHand(ItemStack(Material.BUCKET))

        rig.mock.pluginManager.callEvent(PlayerInteractEntityEvent(player, body, EquipmentSlot.OFF_HAND))
        rig.mock.pluginManager.callEvent(PlayerInteractEntityEvent(player, vanilla, EquipmentSlot.HAND))
        player.inventory.setItemInMainHand(ItemStack(Material.AIR))
        val consumed = PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND)
        consumed.isCancelled = true
        rig.mock.pluginManager.callEvent(consumed)
        assertTrue(offered.isEmpty())
        val empty = PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND)
        rig.mock.pluginManager.callEvent(empty)
        assertTrue(empty.isCancelled)
        assertTrue(offered.single().type.isAir)
        offered.clear()

        player.inventory.setItemInMainHand(ItemStack(Material.BUCKET))
        rig.mock.pluginManager.callEvent(PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND))
        assertEquals(1, offered.size)
    }
}
