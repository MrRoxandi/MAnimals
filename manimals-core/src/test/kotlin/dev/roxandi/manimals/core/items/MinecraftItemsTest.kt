package dev.roxandi.manimals.core.items

import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.testkit.FakeItemProvider
import dev.roxandi.manimals.testkit.ItemProviderContract
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.world.WorldMock

@Tag("R-PRD-01")
class MinecraftItemsTest {
    @BeforeEach
    fun setUp() {
        MockBukkit.mock()
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    @Test
    fun `the vanilla provider keeps the contract`() {
        ItemProviderContract(MinecraftItems, "wheat").check()
    }

    @Test
    fun `an item is the material of its id, with or without the namespace`() {
        assertEquals(Material.WHEAT, MinecraftItems.item("wheat", 1)?.type)
        assertEquals(Material.WHEAT, MinecraftItems.item("minecraft:wheat", 1)?.type)
        assertEquals(5, MinecraftItems.item("wheat", 5)?.amount)
        assertNull(MinecraftItems.item("no_such_item", 1))
    }

    @Test
    fun `an empty hand claims nothing`() {
        assertNull(MinecraftItems.idOf(ItemStack(Material.AIR)))
        assertNull(MinecraftItems.item("air", 1))
    }

    @Test
    fun `a block answers with its type`() {
        val block = WorldMock().getBlockAt(0, 0, 0).apply { type = Material.STONE }

        assertEquals("stone", MinecraftItems.blockIdAt(block))
        block.type = Material.AIR
        assertNull(MinecraftItems.blockIdAt(block))
    }

    @Test
    fun `a provider is found by its namespace and cannot be registered twice`() {
        val providers = CoreItemProviders()
        providers.register(FakeItemProvider("farm", setOf("corn")))

        assertTrue(providers.get("minecraft") === MinecraftItems)
        assertEquals("farm", providers.get("farm")?.namespace)
        assertNull(providers.get("craftengine"))
        assertThrows<IllegalStateException> { providers.register(FakeItemProvider("farm", emptySet())) }
    }

    @Test
    fun `a custom item answers before its vanilla base`() {
        val providers = CoreItemProviders()
        providers.register(FakeItemProvider("farm", setOf("corn")))
        val corn = checkNotNull(providers.get("farm")?.item("corn", 1))
        val wheat = ItemStack(Material.WHEAT)

        assertEquals(ItemRef("farm", "corn"), providers.refOf(corn))
        assertEquals(ItemRef("minecraft", "wheat"), providers.refOf(wheat))
        assertNull(providers.refOf(ItemStack(Material.AIR)))
    }

    @Test
    fun `an item of a reference is looked up in its provider, and an absent provider gives none`() {
        val providers = CoreItemProviders()
        providers.register(FakeItemProvider("farm", setOf("corn")))

        assertNotNull(providers.item(ItemRef("farm", "corn"), 1))
        assertEquals(4, providers.item(ItemRef("farm", "corn"), 4)?.amount)
        assertNull(providers.item(ItemRef("craftengine", "egg"), 1))
        assertNull(providers.item(ItemRef("farm", "rice"), 1))
    }

    @Test
    fun `the providers are frozen after the modules have loaded`() {
        val providers = CoreItemProviders()
        providers.freeze()

        assertThrows<IllegalStateException> { providers.register(FakeItemProvider("farm", emptySet())) }
    }
}
