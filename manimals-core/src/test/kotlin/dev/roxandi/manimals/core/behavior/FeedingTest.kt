package dev.roxandi.manimals.core.behavior

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.core.feeding.QUALITY_KEY
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Item
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private val HUNGER = NamespacedId.of("hunger")

private const val IDLE =
    """
    regions:
      activity:
        initial: idle
        states:
          idle: {}
    """

private const val EAT =
    """
    regions:
      activity:
        initial: eat
        states:
          eat:
            goal: eat{r=4}
    """

private const val GRAZE =
    """
    regions:
      activity:
        initial: graze
        states:
          graze:
            goal: graze{blocks=[grass_block], to=dirt}
    """

/** R-PRD-01 and R-PRD-02: a ration from the tags, the quality of a mouthful, the favourite food and the `fed` event. */
@Tag("R-PRD-01")
class FeedingTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun open(
        behavior: String = IDLE,
        needs: String = "hunger: { diet: ['#grain', '#seeds'], favorite: minecraft:melon_seeds }",
    ): BehaviorRig {
        val rig =
            BehaviorRig(
                mutableMapOf(
                    "species/cow.yml" to horse(behavior, "needs:\n  $needs\n"),
                    "tags/items.yml" to
                        "grain: [minecraft:wheat, minecraft:hay_block]\nseeds: [minecraft:melon_seeds]\n",
                    "tags/diet.yml" to "grain: [grain]\nseeds: [seeds]\n",
                ),
            ).also { this.rig = it }
        val report = rig.load()
        assertTrue(!report.failed, report.diagnostics.toString())
        return rig
    }

    private fun hunger(
        rig: BehaviorRig,
        body: org.bukkit.entity.Mob,
    ): Double = checkNotNull(rig.binder.get(body)).needs[HUNGER] ?: 0.0

    @Test
    @Tag("R-PRD-01")
    fun `a right click in creative feeds without taking the item`() {
        val rig = open()
        val body = rig.spawn("cow")
        val player = rig.mock.addPlayer()
        player.teleport(Location(rig.world, 0.0, 5.0, 0.0))
        player.gameMode = GameMode.CREATIVE
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT, 1))

        val event = PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND)
        rig.mock.pluginManager.callEvent(event)

        assertTrue(event.isCancelled)
        assertEquals(1, player.inventory.itemInMainHand.amount)
    }

    @Test
    @Tag("R-PRD-01")
    fun `a click on something that is not an animal does nothing`() {
        val rig = open()
        val player = rig.mock.addPlayer()
        val other = rig.mock.addPlayer()
        player.teleport(Location(rig.world, 0.0, 5.0, 0.0))
        other.teleport(Location(rig.world, 1.0, 5.0, 0.0))
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT, 1))

        val event = PlayerInteractEntityEvent(player, other, EquipmentSlot.HAND)
        rig.mock.pluginManager.callEvent(event)

        assertFalse(event.isCancelled)
        assertEquals(1, player.inventory.itemInMainHand.amount)
    }

    @Test
    @Tag("R-PRD-01")
    fun `an animal without a diet eats nothing`() {
        val rig = open(needs = "hunger: { decay: 3/h }")
        assertNull(rig.feeding.grass(rig.compiled("cow"), "minecraft:grass_block"))
    }

    @Test
    @Tag("MA-S02")
    fun `visual foraging does not consume wheat or grass even when feeding is enabled`() {
        for (goal in listOf(EAT, GRAZE)) {
            val rig = open(goal)
            val block = rig.world.getBlockAt(0, 4, 0).apply { type = Material.GRASS_BLOCK }
            val config = "capabilities: {behavior: true, needs: true, feeding: true}\npolicies: {forage: visual-forage}"
            assertFalse(rig.reload(mapOf("profiles/ambient.yml" to config)).failed)
            val body = rig.spawn("cow")
            val cow = checkNotNull(rig.binder.get(body))
            rig.control().setNeeds(cow, mapOf(HUNGER to 10.0))
            assertTrue(rig.binder.policies.change(cow, "ambient"))
            val dropped = rig.world.dropItem(body.location, ItemStack(Material.WHEAT, 2))
            rig.run()
            rig.effects.tickGoals()
            assertEquals(2, dropped.itemStack.amount)
            assertEquals(Material.GRASS_BLOCK, block.type)
            assertEquals(10.0, hunger(rig, body))
            rig.close()
            this.rig = null
        }
    }

    @Test
    @Tag("R-PRD-01")
    fun `a dropped stack loses one item and stays when more are left`() {
        val rig = open(EAT)
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))
        val dropped = rig.world.dropItem(Location(rig.world, 0.0, 5.0, 0.0), ItemStack(Material.WHEAT, 2))

        rig.run()
        rig.effects.tickGoals()

        assertEquals(1, dropped.itemStack.amount)
        assertEquals(30.0, hunger(rig, body), 1e-9)
    }

    @Test
    @Tag("R-PRD-01")
    fun `a block that cannot be left keeps the grass but still feeds`() {
        val rig = open(GRAZE.replaceFirst("to=dirt", "to=no_such_block"))
        for (x in -4..4) {
            for (y in 0..8) {
                for (z in -4..4) rig.world.getBlockAt(x, y, z).type = Material.AIR
            }
        }
        rig.world.getBlockAt(0, 4, 0).type = Material.GRASS_BLOCK
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))

        rig.run()
        rig.effects.tickGoals()

        assertEquals(Material.GRASS_BLOCK, rig.world.getBlockAt(0, 4, 0).type)
        assertTrue(rig.logs.any { "no block no_such_block" in it }, rig.logs.toString())
        assertEquals(10.0 + 20.0 * 2.0 / 3.0, hunger(rig, body), 1e-9)
    }

    @Test
    @Tag("R-PRD-01")
    fun `a right click with food feeds the animal and takes one item`() {
        val rig = open()
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))
        rig.control().setWeight(animal, 0.5)
        val player = rig.mock.addPlayer()
        player.teleport(Location(rig.world, 0.0, 5.0, 0.0))
        player.gameMode = GameMode.SURVIVAL
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT, 2))

        val event = PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND)
        rig.mock.pluginManager.callEvent(event)

        assertTrue(event.isCancelled, "vanilla must not breed the cow as well")
        assertEquals(1, player.inventory.itemInMainHand.amount)
        assertEquals(30.0, hunger(rig, body), 1e-9)
        assertEquals(0.52, rig.binder.get(body)?.weight ?: 0.0, 1e-9)
    }

    @Test
    @Tag("R-PRD-01")
    fun `an item outside the diet is not eaten`() {
        val rig = open()
        val body = rig.spawn("cow")
        val snowball = ItemStack(Material.SNOWBALL, 3)
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))
        val player = rig.mock.addPlayer()
        player.teleport(Location(rig.world, 0.0, 5.0, 0.0))
        player.inventory.setItemInMainHand(snowball)

        val event = PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND)
        rig.mock.pluginManager.callEvent(event)

        assertFalse(event.isCancelled)
        assertEquals(3, player.inventory.itemInMainHand.amount)
        assertEquals(10.0, hunger(rig, body), 1e-9)
    }

    @Test
    @Tag("R-PRD-02")
    fun `the quality of a food scales its satisfaction and its weight`() {
        val rig = open()
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))
        rig.control().setWeight(animal, 0.5)
        val player = rig.mock.addPlayer()
        player.teleport(Location(rig.world, 0.0, 5.0, 0.0))
        val best = ItemStack(Material.WHEAT)
        best.editMeta { it.persistentDataContainer.set(QUALITY_KEY, PersistentDataType.INTEGER, 5) }
        player.inventory.setItemInMainHand(best)

        rig.mock.pluginManager.callEvent(PlayerInteractEntityEvent(player, body, EquipmentSlot.HAND))

        assertEquals(10.0 + 20.0 * 5.0 / 3.0, hunger(rig, body), 1e-9)
        assertEquals(0.5 + 0.02 * 5.0 / 3.0, rig.binder.get(body)?.weight ?: 0.0, 1e-9)
    }

    @Test
    @Tag("R-PRD-02")
    fun `a favourite food is recognised by item`() {
        val rig = open()
        val cow = rig.compiled("cow")
        assertTrue(checkNotNull(rig.feeding.food(cow, ItemStack(Material.MELON_SEEDS))).favorite)
        assertFalse(checkNotNull(rig.feeding.food(cow, ItemStack(Material.WHEAT))).favorite)
        assertEquals("minecraft:melon_seeds", rig.feeding.food(cow, ItemStack(Material.MELON_SEEDS))?.item)
    }

    @Test
    @Tag("R-PRD-02")
    fun `a favourite ration accepts all of its items`() {
        val rig = open(needs = "hunger: { diet: ['#grain', '#seeds'], favorite: grain }")
        val cow = rig.compiled("cow")
        assertTrue(checkNotNull(rig.feeding.food(cow, ItemStack(Material.WHEAT))).favorite)
        assertTrue(checkNotNull(rig.feeding.food(cow, ItemStack(Material.HAY_BLOCK))).favorite)
        assertFalse(checkNotNull(rig.feeding.food(cow, ItemStack(Material.MELON_SEEDS))).favorite)
    }

    @Test
    @Tag("R-PRD-01")
    fun `a bite waits for contact even without a model and never consumes twice`() {
        val rig = open(EAT.replace("r=4", "r=4, bite=peck, contact=6"))
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))
        val item = rig.world.dropItem(body.location, ItemStack(Material.WHEAT, 2))
        rig.run()
        rig.effects.tickGoals()
        rig.clock.advanceTicks(5)
        rig.effects.tickGoals()
        assertEquals(2, item.itemStack.amount)
        rig.clock.advanceTicks(1)
        repeat(2) { rig.effects.tickGoals() }
        assertEquals(1, item.itemStack.amount)
        assertEquals(30.0, hunger(rig, body), 1e-9)
    }

    @Test
    fun `a dropped food is eaten with the eat goal`() {
        val rig = open(EAT)
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))
        rig.world.dropItem(Location(rig.world, 0.0, 5.0, 0.0), ItemStack(Material.WHEAT))

        rig.run()
        rig.effects.tickGoals()

        assertTrue(
            rig.world.entities
                .filterIsInstance<Item>()
                .isEmpty(),
            "the item is gone",
        )
        assertEquals(30.0, hunger(rig, body), 1e-9)
    }

    @Test
    @Tag("R-PRD-01")
    fun `a cow leaves a block placed on its grazing target alone`() {
        val rig = open(GRAZE)
        for (x in -4..4) {
            for (y in 0..8) {
                for (z in -4..4) rig.world.getBlockAt(x, y, z).type = Material.AIR
            }
        }
        val block = rig.world.getBlockAt(2, 4, 0)
        block.type = Material.GRASS_BLOCK
        val body = rig.spawn("cow")
        rig.control().setNeeds(checkNotNull(rig.binder.get(body)), mapOf(HUNGER to 10.0))
        rig.run()
        rig.effects.tickGoals()
        block.type = Material.CHEST
        body.teleport(Location(rig.world, 2.5, 5.0, 0.5))
        rig.effects.tickGoals()
        assertEquals(Material.CHEST, block.type)
        assertEquals(10.0, hunger(rig, body))
    }

    @Test
    fun `disabled feeding leaves grass intact`() {
        val rig = open(GRAZE)
        rig.feedingEnabled = false
        val block = rig.world.getBlockAt(0, 4, 0)
        block.type = Material.GRASS_BLOCK
        rig.spawn("cow")
        rig.run()
        rig.effects.tickGoals()
        assertEquals(Material.GRASS_BLOCK, block.type)
    }

    @Test
    @Tag("R-PRD-01")
    fun `grazing turns the grass into dirt and feeds by the grass quality`() {
        val rig = open(GRAZE)
        // A clean ground: MockBukkit's world answers grass in places the test did not build.
        for (x in -4..4) {
            for (y in 0..8) {
                for (z in -4..4) rig.world.getBlockAt(x, y, z).type = Material.AIR
            }
        }
        rig.world.getBlockAt(0, 4, 0).type = Material.GRASS_BLOCK
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))

        rig.run()
        rig.effects.tickGoals()

        assertEquals(Material.DIRT, rig.world.getBlockAt(0, 4, 0).type)
        assertEquals(10.0 + 20.0 * 2.0 / 3.0, hunger(rig, body), 1e-9)
    }
}
