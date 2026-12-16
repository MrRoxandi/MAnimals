package dev.roxandi.manimals.bridge.customcrops

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import net.momirealms.customcrops.api.CustomCropsAPI
import net.momirealms.customcrops.api.core.block.BreakReason
import net.momirealms.customcrops.api.core.block.CropBlock
import net.momirealms.customcrops.api.core.block.CustomCropsBlock
import net.momirealms.customcrops.api.core.mechanic.crop.CropConfig
import net.momirealms.customcrops.api.core.world.BlockPos
import net.momirealms.customcrops.api.core.world.ChunkPos
import net.momirealms.customcrops.api.core.world.CustomCropsBlockState
import net.momirealms.customcrops.api.core.world.CustomCropsChunk
import net.momirealms.customcrops.api.core.world.CustomCropsSection
import net.momirealms.customcrops.api.core.world.CustomCropsWorld
import net.momirealms.customcrops.api.core.world.Pos3
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.inventory.EquipmentSlot
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.world.WorldMock
import java.util.Optional

private const val TOMATO = "customcrops:tomato"

/** R-BRG-05: the plantings, the eating, the manure and the tilling of CustomCrops, against its mocked API. */
@Tag("R-BRG-05")
class CustomCropsProviderTest {
    private val api = mockk<CustomCropsAPI>()
    private val crops = mockk<CustomCropsWorld<*>>()
    private val chunk = mockk<CustomCropsChunk>()
    private val section = mockk<CustomCropsSection>()
    private val state = mockk<CustomCropsBlockState>()
    private val crop = mockk<CropBlock>()
    private val config = mockk<CropConfig>()
    private lateinit var world: WorldMock
    private lateinit var provider: CustomCropsProvider
    private var local = true

    @BeforeEach
    fun setUp() {
        MockBukkit.mock(
            object : org.mockbukkit.mockbukkit.ServerMock() {
                override fun isOwnedByCurrentRegion(
                    world: World,
                    chunkX: Int,
                    chunkZ: Int,
                ) = local
            },
        )
        world = WorldMock()
        every { api.getCustomCropsWorld(any<World>()) } returns crops
        every { crops.bukkitWorld() } returns world
        every { crops.getLoadedBlockState(any()) } returns Optional.of(state)
        every { api.addPointToCrop(any(), any()) } just Runs
        every { api.simulatePlayerBreakCrop(any(), any(), any(), any()) } just Runs
        every { state.type() } returns crop
        every { crop.config(state) } returns config
        every { crop.id(state) } returns "tomato"
        every { config.maxPoints() } returns 10
        every { crop.point(state) } returns 10
        provider =
            CustomCropsProvider(
                object : CustomCropsGlue {
                    override fun api(): CustomCropsAPI = this@CustomCropsProviderTest.api
                },
            )
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    private fun block(
        x: Int = 5,
        y: Int = 6,
        z: Int = 2,
    ) = world.getBlockAt(x, y, z)

    @Test
    fun `a ripe planting of the plugin is a crop of the content reference`() {
        val found = checkNotNull(provider.cropAt(block()))

        assertEquals(TOMATO, found.id)
        assertTrue(found.ripe)
        assertEquals(block(), found.block)
    }

    @Test
    fun `a planting before its last point is not ripe`() {
        every { crop.point(state) } returns 3

        assertFalse(checkNotNull(provider.cropAt(block())).ripe)
    }

    @Test
    fun `a custom block that is not a crop, and a block without a state, are no crops`() {
        every { state.type() } returns mockk<CustomCropsBlock>()
        assertNull(provider.cropAt(block()))

        every { crops.getLoadedBlockState(any()) } returns Optional.empty()
        assertNull(provider.cropAt(block()))
    }

    @Test
    fun `a planting without the config of its plugin is no crop`() {
        every { crop.config(state) } returns null

        assertNull(provider.cropAt(block()))
    }

    @Test
    @Tag("R-SIM-10")
    fun `foreign chunks are skipped before asking the crop plugin for their contents`() {
        local = false
        assertTrue(provider.cropsAround(Location(world, 0.0, 10.0, 0.0), 8.0).isEmpty())
    }

    @Test
    fun `the plantings of the loaded chunks around the animal are found`() {
        every { chunk.chunkPos() } returns ChunkPos.of(0, 0)
        every { chunk.sections() } returns arrayOf(section)
        every { section.blockMap() } returns mapOf(BlockPos.fromPos3(Pos3(5, 6, 2)) to state)
        every { crops.getLoadedChunk(any()) } returns Optional.empty()
        every { crops.getLoadedChunk(ChunkPos.of(0, 0)) } returns Optional.of(chunk)

        val found = provider.cropsAround(block().location, 2.0)

        assertEquals(listOf(TOMATO), found.map { it.id })
    }

    @Test
    fun `a planting beyond the radius is not found`() {
        every { chunk.chunkPos() } returns ChunkPos.of(0, 0)
        every { chunk.sections() } returns arrayOf(section)
        every { section.blockMap() } returns mapOf(BlockPos.fromPos3(Pos3(5, 6, 2)) to state)
        every { crops.getLoadedChunk(any()) } returns Optional.of(chunk)

        assertTrue(provider.cropsAround(Location(world, 5.0, 8.0, 2.0), 0.5).isEmpty())
    }

    @Test
    fun `eating asks the plugin to break the planting with its own reason`() {
        val found = checkNotNull(provider.cropAt(block()))

        assertTrue(provider.eat(found))
        verify(exactly = 1) {
            api.simulatePlayerBreakCrop(null, EquipmentSlot.HAND, found.block.location, BreakReason.CUSTOM)
        }
    }

    @Test
    fun `the manure raises the points of a planting that is not ripe`() {
        every { crop.point(state) } returns 3
        val found = checkNotNull(provider.cropAt(block()))

        assertTrue(provider.fertilize(found))
        verify(exactly = 1) { api.addPointToCrop(found.block.location, 1) }
    }

    @Test
    fun `a ripe planting takes no more manure`() {
        assertFalse(provider.fertilize(checkNotNull(provider.cropAt(block()))))
        verify(exactly = 0) { api.addPointToCrop(any(), any()) }
    }

    @Test
    fun `the ground is tilled into farmland and a block that is no ground is not`() {
        val dirt = block().apply { type = Material.DIRT }
        val stone = world.getBlockAt(6, 6, 2).apply { type = Material.STONE }

        assertTrue(provider.till(dirt))
        assertEquals(Material.FARMLAND, dirt.type)
        assertFalse(provider.till(stone))
        assertEquals(Material.STONE, stone.type)
    }
}
