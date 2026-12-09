package dev.roxandi.manimals.bridge.craftengine

import dev.roxandi.manimals.testkit.ItemProviderContract
import io.mockk.every
import io.mockk.mockk
import net.momirealms.craftengine.core.block.BlockDefinition
import net.momirealms.craftengine.core.block.BlockManager
import net.momirealms.craftengine.core.entity.player.Player
import net.momirealms.craftengine.core.item.BuildableItem
import net.momirealms.craftengine.core.item.Item
import net.momirealms.craftengine.core.item.ItemManager
import net.momirealms.craftengine.core.util.Key
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.world.WorldMock
import java.util.Optional

private const val EGG = "farm:egg"
private const val TROUGH = "farm:trough"

@Tag("R-BRG-03")
class CraftEngineItemProviderTest {
    private val items = mockk<ItemManager>()
    private val blocks = mockk<BlockManager>()
    private lateinit var egg: ItemStack
    private lateinit var provider: CraftEngineItemProvider

    @BeforeEach
    fun setUp() {
        MockBukkit.mock()
        egg = ItemStack(Material.EGG)
        provider =
            CraftEngineItemProvider(
                items,
                blocks,
                object : CraftEngineGlue {
                    override fun toStack(item: Item): ItemStack? = egg

                    override fun idOf(stack: ItemStack): String? = EGG.takeIf { stack === egg }

                    override fun idOf(block: Block): String? = TROUGH.takeIf { block.type == Material.OAK_FENCE }
                },
            )
        val buildable = mockk<BuildableItem>()
        every { buildable.buildItem(null as Player?) } returns mockk<Item>()
        every { items.getBuildableItem(any()) } returns Optional.empty()
        every { items.getBuildableItem(Key.of(EGG)) } returns Optional.of(buildable)
        every { blocks.loadedBlocks() } returns mapOf(Key.of(TROUGH) to mockk<BlockDefinition>())
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    @Test
    fun `an id is asked of CraftEngine without the provider prefix`() {
        ItemProviderContract(provider, EGG).check()

        assertNotNull(provider.item(EGG, 1))
        assertEquals(4, provider.item(EGG, 4)?.amount)
        assertEquals(1, provider.item(EGG, 0)?.amount)
        assertNull(provider.item("farm:rice", 1))
        assertEquals(EGG, provider.idOf(egg))
    }

    @Test
    fun `a block of CraftEngine answers as an id, another block does not`() {
        val world = WorldMock()
        val fence = world.getBlockAt(0, 0, 0).apply { type = Material.OAK_FENCE }
        val stone = world.getBlockAt(1, 0, 0).apply { type = Material.STONE }

        assertEquals(TROUGH, provider.blockIdAt(fence))
        assertNull(provider.blockIdAt(stone))
        assertTrue(provider.hasBlock(TROUGH))
        assertTrue(!provider.hasBlock("farm:rice"))
    }
}
