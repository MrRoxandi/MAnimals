package dev.roxandi.manimals.core.stations

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.StationType
import dev.roxandi.manimals.api.StationUse
import dev.roxandi.manimals.core.behavior.BehaviorRig
import dev.roxandi.manimals.core.behavior.Context
import dev.roxandi.manimals.core.behavior.horse
import org.bukkit.Material
import org.bukkit.block.Container
import org.bukkit.block.data.Levelled
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

private const val HUNGER_ID = "hunger"

private const val THIRST_ID = "thirst"

private val HUNGER = NamespacedId.of(HUNGER_ID)

private val THIRST = NamespacedId.of(THIRST_ID)

private const val FEED =
    """
    regions:
      activity:
        initial: use
        states:
          use:
            goal: use_station{type=feed, r=16}
    """

private const val DRINK =
    """
    regions:
      activity:
        initial: use
        states:
          use:
            goal: use_station{type=water, r=16}
    """

private const val LOOK =
    """
    triggers:
      - on: spawn
        do:
          - particles{p=flame} @station{type=feed}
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
            goal: eat{r=16}
    """

private const val HOME =
    """
    regions:
      activity:
        initial: home
        states:
          home:
            goal: move_to{target=home}
    """

private fun type(
    path: String,
    use: StationUse,
): StationType =
    object : StationType {
        override val id: NamespacedId = NamespacedId.of(path)
        override val use: StationUse = use
    }

/** R-STN-01 and R-STN-02: the `@station` targeter, and an animal that walks to a feeder or a drinker and uses it. */
@Tag("R-STN-02")
class StationBehaviorTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun open(
        behavior: String,
        needs: String = "hunger: { diet: ['#grain'] }\n  thirst: { decay: 6/h }",
    ): BehaviorRig {
        val rig =
            BehaviorRig(
                mutableMapOf(
                    "species/cow.yml" to horse(behavior, "needs:\n  $needs\n"),
                    "tags/items.yml" to "grain: [minecraft:wheat]\n",
                    "tags/diet.yml" to "grain: [grain]\n",
                ),
            ).also { this.rig = it }
        val report = rig.load()
        assertTrue(!report.failed, report.diagnostics.toString())
        return rig
    }

    private fun visual(
        behavior: String,
        path: String,
        use: StationUse,
    ): BehaviorRig {
        val rig = open(behavior)
        val config = "capabilities: {behavior: true, stations: true, feeding: true}\npolicies: {forage: visual-forage}"
        assertTrue(!rig.reload(mapOf("profiles/ambient.yml" to config)).failed)
        rig.registries.stations.register(type(path, use))
        val body = rig.spawn("cow")
        assertTrue(rig.binder.policies.change(checkNotNull(rig.binder.get(body)), "ambient"))
        return rig
    }

    @Test
    @Tag("MA-S02")
    fun `visual forage leaves water levels unchanged`() {
        val rig = visual(DRINK, "water", StationUse.DRINK)
        val block = rig.world.getBlockAt(1, 5, 0).apply { type = Material.WATER_CAULDRON }
        block.blockData = (block.blockData as Levelled).apply { level = 3 }
        rig.stations.placed(block)
        rig.run()
        rig.effects.tickGoals()
        assertEquals(3, (block.blockData as Levelled).level)
    }

    @Test
    @Tag("MA-S02")
    fun `visual forage visits but never empties a feeder`() {
        val rig = visual(FEED, "feed", StationUse.FEED)
        val block = rig.world.getBlockAt(1, 5, 0).apply { type = Material.BARREL }
        val barrel = block.state as Container
        barrel.inventory.addItem(ItemStack(Material.WHEAT, 2))
        rig.stations.placed(block)
        rig.run()
        rig.effects.tickGoals()
        assertEquals(2, barrel.inventory.getItem(0)?.amount)
    }

    @Test
    @Tag("R-STN-02")
    fun `an animal walks to a feeder, eats one item out of it and is fed`() {
        val rig = open(FEED)
        rig.registries.stations.register(type("feed", StationUse.FEED))
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))
        val block = rig.world.getBlockAt(1, 5, 0).apply { type = Material.BARREL }
        val barrel = checkNotNull(block.state as? Container) { "a barrel is a container" }
        barrel.inventory.addItem(ItemStack(Material.WHEAT, 2))
        rig.stations.placed(block)

        rig.run()
        rig.effects.tickGoals()

        assertEquals(1, barrel.inventory.getItem(0)?.amount, "one item of the feeder is eaten")
        assertEquals(
            30.0,
            rig.binder
                .get(body)
                ?.needs
                ?.get(HUNGER) ?: 0.0,
            1e-9,
        )
    }

    @Test
    @Tag("R-STN-02")
    fun `an empty feeder feeds nobody`() {
        val rig = open(FEED)
        rig.registries.stations.register(type("feed", StationUse.FEED))
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))
        val block = rig.world.getBlockAt(1, 5, 0).apply { type = Material.BARREL }
        rig.stations.placed(block)

        rig.run()
        rig.effects.tickGoals()

        assertEquals(
            10.0,
            rig.binder
                .get(body)
                ?.needs
                ?.get(HUNGER) ?: 0.0,
            1e-9,
        )
        assertTrue(rig.logs.none { "feeder" in it }, rig.logs.toString())
    }

    @Test
    @Tag("R-STN-02")
    fun `an animal drinks a level of a full cauldron and its thirst rises`() {
        val rig = open(DRINK)
        rig.registries.stations.register(type("water", StationUse.DRINK))
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(THIRST to 10.0))
        val block = rig.world.getBlockAt(1, 5, 0).apply { type = Material.WATER_CAULDRON }
        val data = checkNotNull(block.blockData as? Levelled)
        data.level = 3
        block.blockData = data
        rig.stations.placed(block)

        rig.run()
        rig.effects.tickGoals()

        assertEquals(
            30.0,
            rig.binder
                .get(body)
                ?.needs
                ?.get(THIRST) ?: 0.0,
            1e-9,
        )
        assertEquals(2, (block.blockData as Levelled).level, "a drink empties the cauldron by one level")
    }

    @Test
    fun `the last drink empties the cauldron and a second animal finds no water`() {
        val rig = open(DRINK)
        rig.registries.stations.register(type("water", StationUse.DRINK))
        val block = rig.world.getBlockAt(1, 5, 0).apply { type = Material.WATER_CAULDRON }
        block.blockData = (block.blockData as Levelled).apply { level = 1 }
        rig.stations.placed(block)
        for (expected in listOf(30.0, 10.0)) {
            val body = rig.spawn("cow")
            rig.control().setNeeds(checkNotNull(rig.binder.get(body)), mapOf(THIRST to 10.0))
            rig.run()
            rig.effects.tickGoals()
            assertEquals(Material.CAULDRON, block.type)
            assertNull(rig.stations.stationAt(block))
            assertEquals(
                expected,
                rig.binder
                    .get(body)
                    ?.needs
                    ?.get(THIRST),
            )
        }
    }

    @Test
    @Tag("R-STN-02")
    fun `an animal without thirst does not drink`() {
        val rig = open(DRINK, "hunger: { diet: ['#grain'] }")
        rig.registries.stations.register(type("water", StationUse.DRINK))
        val body = rig.spawn("cow")
        val block = rig.world.getBlockAt(1, 5, 0).apply { type = Material.WATER_CAULDRON }
        val data = checkNotNull(block.blockData as? Levelled)
        data.level = 3
        block.blockData = data
        rig.stations.placed(block)

        rig.run()
        rig.effects.tickGoals()

        assertEquals(3, (block.blockData as Levelled).level, "the cauldron stays full")
        assertTrue(
            rig.binder
                .get(body)
                ?.needs
                ?.containsKey(THIRST) != true,
        )
    }

    @Test
    @Tag("R-STN-02")
    fun `without dropped food the eat goal walks to a feeder`() {
        val rig = open(EAT)
        rig.registries.stations.register(type("feed", StationUse.FEED))
        val body = rig.spawn("cow")
        val animal = checkNotNull(rig.binder.get(body))
        rig.control().setNeeds(animal, mapOf(HUNGER to 10.0))
        val block = rig.world.getBlockAt(1, 5, 0).apply { type = Material.BARREL }
        val barrel = checkNotNull(block.state as? Container)
        barrel.inventory.addItem(ItemStack(Material.WHEAT))
        rig.stations.placed(block)

        rig.run()
        rig.effects.tickGoals()

        assertEquals(null, barrel.inventory.getItem(0), "the feeder is empty after the mouthful")
        assertEquals(
            30.0,
            rig.binder
                .get(body)
                ?.needs
                ?.get(HUNGER) ?: 0.0,
            1e-9,
        )
    }

    @Test
    @Tag("R-STN-03")
    fun `home is the nearest stall`() {
        val rig = open(HOME)
        rig.stations.add(type("stall", StationUse.HOME), org.bukkit.Location(rig.world, 4.0, 5.0, 0.0))
        rig.spawn("cow")

        rig.run()
        rig.effects.tickGoals()

        assertTrue(rig.effects.done.any { it == "walk 4 0 1.0" }, rig.effects.done.toString())
    }

    @Test
    @Tag("R-STN-01")
    fun `a station targeter finds the station of its type for an action`() {
        val rig = open(LOOK)
        rig.registries.stations.register(type("feed", StationUse.FEED))
        val block = rig.world.getBlockAt(4, 5, 0).apply { type = Material.BARREL }
        rig.stations.placed(block)
        rig.spawn("cow")

        rig.run()

        assertTrue(rig.effects.done.any { it.startsWith("particles flame") }, rig.effects.done.toString())
        assertTrue(Context.REGION in rig.effects.contexts, "a station action runs in the region of its station")
    }
}
