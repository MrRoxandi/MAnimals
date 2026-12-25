package dev.roxandi.manimals.core.stations

import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.StationType
import dev.roxandi.manimals.api.StationUse
import dev.roxandi.manimals.core.behavior.BehaviorRig
import dev.roxandi.manimals.core.behavior.horse
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.CauldronLevelChangeEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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

private fun type(
    path: String,
    use: StationUse,
): StationType =
    object : StationType {
        override val id: NamespacedId = NamespacedId.of(path)
        override val use: StationUse = use
    }

/** R-STN-01 and R-STN-03: the index of the stations by chunk, its blocks, the dirt of a stall and cleaning it. */
class StationsTest {
    private var rig: BehaviorRig? = null

    @AfterEach
    fun tearDown() {
        rig?.close()
    }

    private fun open(config: String? = null): BehaviorRig {
        val rig =
            BehaviorRig(
                mutableMapOf("species/cow.yml" to horse(IDLE)),
                config,
            ).also { this.rig = it }
        val report = rig.load()
        assertTrue(!report.failed, report.diagnostics.toString())
        return rig
    }

    @Test
    @Tag("R-STN-02")
    fun `filling and emptying a placed cauldron updates the drinker index only when allowed`() {
        val rig = open()
        rig.registries.stations.register(type("water", StationUse.DRINK))
        val block = rig.world.getBlockAt(1, 5, 0).apply { type = Material.CAULDRON }
        rig.stations.placed(block)

        fun fill(cancelled: Boolean = false) {
            val full = block.state.apply { type = Material.WATER_CAULDRON }
            val event = CauldronLevelChangeEvent(block, null, CauldronLevelChangeEvent.ChangeReason.BUCKET_EMPTY, full)
            event.isCancelled = cancelled
            rig.mock.pluginManager.callEvent(event)
        }
        fill(cancelled = true)
        assertNull(rig.stations.stationAt(block))
        fill()
        assertEquals(StationUse.DRINK, rig.stations.stationAt(block)?.use)
        block.type = Material.WATER_CAULDRON
        val empty = block.state.apply { type = Material.CAULDRON }
        rig.mock.pluginManager.callEvent(
            CauldronLevelChangeEvent(block, null, CauldronLevelChangeEvent.ChangeReason.BUCKET_FILL, empty),
        )
        assertNull(rig.stations.stationAt(block))
        block.type = Material.CAULDRON
        fill()
        assertEquals(StationUse.DRINK, rig.stations.stationAt(block)?.use)
    }

    @Test
    @Tag("R-STN-01")
    fun `a station is indexed by the block events and found without scanning the blocks`() {
        val rig = open()
        rig.registries.stations.register(type("feed", StationUse.FEED))
        // A barrel of the world that the index never saw is not a station: the search reads no blocks.
        val block = rig.world.getBlockAt(3, 5, 0).apply { type = Material.BARREL }
        assertNull(rig.stations.stationAt(block))
        assertNull(rig.stations.nearest(Location(rig.world, 0.0, 5.0, 0.0), 16.0))

        rig.stations.placed(block)

        val station = checkNotNull(rig.stations.stationAt(block))
        assertEquals(StationUse.FEED, station.use)
        assertEquals(station, rig.stations.nearest(Location(rig.world, 0.0, 5.0, 0.0), 16.0))

        rig.stations.broken(block)
        assertNull(rig.stations.stationAt(block))
    }

    @Test
    @Tag("R-STN-01")
    fun `a search finds only the stations within its radius and of its type`() {
        val rig =
            open(
                """
            stations:
              blocks: { minecraft:barrel: feed, minecraft:water_cauldron: water }
            """,
            )
        rig.registries.stations.register(type("feed", StationUse.FEED))
        rig.registries.stations.register(type("water", StationUse.DRINK))
        val feed = rig.world.getBlockAt(2, 5, 0).apply { type = Material.BARREL }
        val water = rig.world.getBlockAt(40, 5, 0).apply { type = Material.WATER_CAULDRON }
        rig.stations.placed(feed)
        rig.stations.placed(water)
        val here = Location(rig.world, 0.0, 5.0, 0.0)

        assertEquals(
            2,
            rig.stations
                .nearest(here, 4.0)
                ?.at
                ?.blockX,
        )
        assertNull(rig.stations.nearest(here, 4.0, type = "water"))
        assertEquals(
            40,
            rig.stations
                .nearest(here, 64.0, type = "water")
                ?.at
                ?.blockX,
        )
        assertEquals(
            40,
            rig.stations
                .nearest(here, 64.0, use = StationUse.DRINK)
                ?.at
                ?.blockX,
        )
    }

    @Test
    @Tag("R-STN-01")
    @Suppress("DEPRECATION")
    fun `a place event adds a station and a break event removes it`() {
        val rig = open()
        rig.registries.stations.register(type("feed", StationUse.FEED))
        val against = rig.world.getBlockAt(6, 4, 0).apply { type = Material.STONE }
        val barrel = rig.world.getBlockAt(6, 5, 0).apply { type = Material.BARREL }
        val player = rig.mock.addPlayer()

        rig.mock.pluginManager.callEvent(
            BlockPlaceEvent(
                barrel,
                barrel.state,
                against,
                ItemStack(Material.BARREL),
                player,
                true,
                EquipmentSlot.HAND,
            ),
        )
        assertNotNull(rig.stations.stationAt(barrel), "a placed barrel is a feeder")

        rig.mock.pluginManager.callEvent(BlockBreakEvent(barrel, player))
        assertNull(rig.stations.stationAt(barrel), "a broken barrel is not")
    }

    @Test
    @Tag("R-STN-01")
    fun `a block that the config does not name is not a station`() {
        val rig = open()
        rig.world.getBlockAt(2, 5, 0).type = Material.STONE

        assertNull(rig.stations.stationAt(rig.world.getBlockAt(2, 5, 0)))
    }

    @Test
    @Tag("R-STN-03")
    fun `the dirt of a stall comes in minutes, not in every turn, and a dead animal owes nothing`() {
        val rig =
            open(
                """
                stations:
                  blocks: { minecraft:hay_block: stall }
                """,
            )
        rig.registries.stations.register(type("stall", StationUse.HOME))
        val block = rig.world.getBlockAt(4, 5, 0).apply { type = Material.HAY_BLOCK }
        rig.stations.placed(block)
        val station = checkNotNull(rig.stations.stationAt(block))
        val body = rig.spawn("cow")

        repeat(19) { rig.stations.simulate(body, 60) }
        assertEquals(0.0, rig.stations.dirt(station), 1e-9)
        rig.stations.simulate(body, 60)
        assertEquals(0.25 * 1_200 / 72_000, rig.stations.dirt(station), 1e-9)

        rig.stations.simulate(body, 600)
        rig.stations.forget(body.uniqueId)
        rig.stations.simulate(body, 600)
        assertEquals(0.25 * 1_200 / 72_000, rig.stations.dirt(station), 1e-9)
    }

    @Test
    @Tag("R-STN-03")
    @Suppress("DEPRECATION")
    fun `the animals near a stall add dirt that a tool cleans`() {
        val rig =
            open(
                """
                stations:
                  blocks: { minecraft:hay_block: stall }
                """,
            )
        rig.registries.stations.register(type("stall", StationUse.HOME))
        val block = rig.world.getBlockAt(4, 5, 0).apply { type = Material.HAY_BLOCK }
        rig.stations.placed(block)
        val station = checkNotNull(rig.stations.stationAt(block))
        val body = rig.spawn("cow")

        rig.stations.simulate(body, 72_000)

        assertEquals(0.25, rig.stations.dirt(station), 1e-9)

        val player = rig.mock.addPlayer()
        player.teleport(Location(rig.world, 1.0, 5.0, 0.0))
        player.inventory.setItemInMainHand(ItemStack(Material.IRON_SHOVEL))
        val event =
            PlayerInteractEvent(
                player,
                Action.RIGHT_CLICK_BLOCK,
                player.inventory.itemInMainHand,
                block,
                org.bukkit.block.BlockFace.UP,
                EquipmentSlot.HAND,
            )
        rig.mock.pluginManager.callEvent(event)

        assertTrue(event.isCancelled, "a full shovel cleans the stall")
        assertEquals(0.0, rig.stations.dirt(station), 1e-9)
        assertFalse(rig.stations.clean(station), "a clean stall has nothing to clean")
    }

    @Test
    @Tag("R-STN-03")
    @Suppress("DEPRECATION")
    fun `a tool that does not clean leaves the dirt`() {
        val rig =
            open(
                """
                stations:
                  blocks: { minecraft:hay_block: stall }
                """,
            )
        rig.registries.stations.register(type("stall", StationUse.HOME))
        val block = rig.world.getBlockAt(4, 5, 0).apply { type = Material.HAY_BLOCK }
        rig.stations.placed(block)
        val station = checkNotNull(rig.stations.stationAt(block))
        rig.stations.addDirt(station, 0.5)

        val player = rig.mock.addPlayer()
        player.inventory.setItemInMainHand(ItemStack(Material.WHEAT))
        val event =
            PlayerInteractEvent(
                player,
                Action.RIGHT_CLICK_BLOCK,
                player.inventory.itemInMainHand,
                block,
                org.bukkit.block.BlockFace.UP,
                EquipmentSlot.HAND,
            )
        rig.mock.pluginManager.callEvent(event)

        assertFalse(event.isCancelled)
        assertNotNull(rig.stations.stationAt(block))
        assertEquals(0.5, rig.stations.dirt(station), 1e-9)
    }

    @Test
    @Tag("R-STN-03")
    @Suppress("DEPRECATION")
    fun `a click that is not a clean of a stall is left alone`() {
        val rig =
            open(
                """
                stations:
                  blocks: { minecraft:hay_block: stall, minecraft:barrel: feed }
                """,
            )
        rig.registries.stations.register(type("stall", StationUse.HOME))
        rig.registries.stations.register(type("feed", StationUse.FEED))
        val stall = rig.world.getBlockAt(4, 5, 0).apply { type = Material.HAY_BLOCK }
        val feeder = rig.world.getBlockAt(6, 5, 0).apply { type = Material.BARREL }
        val plain = rig.world.getBlockAt(8, 5, 0).apply { type = Material.STONE }
        rig.stations.placed(stall)
        rig.stations.placed(feeder)
        rig.stations.addDirt(checkNotNull(rig.stations.stationAt(stall)), 0.5)
        val player = rig.mock.addPlayer()

        fun click(
            action: Action,
            item: ItemStack?,
            block: org.bukkit.block.Block,
            hand: EquipmentSlot = EquipmentSlot.HAND,
        ): Boolean {
            val event = PlayerInteractEvent(player, action, item, block, org.bukkit.block.BlockFace.UP, hand)
            rig.mock.pluginManager.callEvent(event)
            return event.isCancelled
        }

        val shovel = ItemStack(Material.IRON_SHOVEL)
        assertFalse(click(Action.LEFT_CLICK_BLOCK, shovel, stall), "only a right click cleans")
        assertFalse(click(Action.RIGHT_CLICK_BLOCK, shovel, stall, EquipmentSlot.OFF_HAND), "only the main hand cleans")
        assertFalse(click(Action.RIGHT_CLICK_BLOCK, shovel, plain), "a plain block is no station")
        assertFalse(click(Action.RIGHT_CLICK_BLOCK, shovel, feeder), "a feeder has no dirt to clean")
        assertFalse(click(Action.RIGHT_CLICK_BLOCK, null, stall), "an empty hand cleans nothing")
        assertEquals(0.5, rig.stations.dirt(checkNotNull(rig.stations.stationAt(stall))), 1e-9)
    }

    @Test
    @Tag("R-STN-01")
    fun `a block of an unregistered type is reported once and the dirt of a stall is capped and dropped with it`() {
        val rig = open()
        val logs = mutableListOf<String>()
        val registry =
            dev.roxandi.manimals.core.registry
                .SimpleRegistry<StationType>("station type")
        registry.register(type("stall", StationUse.HOME))
        val settings =
            StationSettings(blocks = mapOf("minecraft:hay_block" to "manimals:stall", "minecraft:barrel" to "ghost"))
        val stations = Stations({ registry }, { settings }, logs::add)
        val hay = rig.world.getBlockAt(4, 5, 0).apply { type = Material.HAY_BLOCK }
        val barrel = rig.world.getBlockAt(6, 5, 0).apply { type = Material.BARREL }

        stations.placed(barrel)
        stations.placed(barrel)
        stations.placed(hay)

        assertEquals(1, logs.size, "the unknown type is reported once")
        assertNull(stations.stationAt(barrel))
        val stall = checkNotNull(stations.stationAt(hay))
        assertNull(stations.nearest(hay.location, 8.0, use = StationUse.FEED))
        assertEquals(stall, stations.nearest(hay.location, 8.0, type = "manimals:stall", use = StationUse.HOME))
        assertNull(stations.nearest(hay.location, 8.0, type = "other"))
        stations.addDirt(stall, 0.8)
        stations.addDirt(stall, 0.8)
        stations.addDirt(stall, -1.0)
        assertEquals(1.0, stations.dirt(stall), 1e-9)

        stations.broken(hay)

        assertNull(stations.stationAt(hay))
        assertEquals(0.0, stations.dirt(stall), 1e-9)
    }
}
