package dev.roxandi.manimals.bridge.template

import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.providers.ItemProvider
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.ItemRef
import dev.roxandi.manimals.testkit.ItemProviderContract
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockbukkit.mockbukkit.MockBukkit
import org.mockbukkit.mockbukkit.world.WorldMock

class TemplateBridgeTest {
    @BeforeEach
    fun setUp() {
        MockBukkit.mock()
    }

    @AfterEach
    fun tearDown() {
        MockBukkit.unmock()
    }

    @Test
    fun `the sample provider keeps the contract`() {
        ItemProviderContract(TemplateItems, TemplateItems.SAMPLE).check()
    }

    @Test
    fun `a stone without the marker is not the sample item`() {
        assertNull(TemplateItems.idOf(ItemStack(Material.STONE)))
        assertNull(TemplateItems.item("other", 1))
        assertEquals(1, TemplateItems.item(TemplateItems.SAMPLE, 0)?.amount)
    }

    @Test
    fun `the marker of another provider is not ours`() {
        val marker = NamespacedKey("manimals", "template_item")
        val foreign =
            ItemStack(Material.STONE).apply {
                itemMeta =
                    itemMeta.apply {
                        persistentDataContainer.set(marker, PersistentDataType.STRING, "farm:corn")
                    }
            }

        assertNull(TemplateItems.idOf(foreign))
    }

    @Test
    fun `a block answers with its type`() {
        val world = WorldMock()
        val stone = world.getBlockAt(0, 0, 0).apply { type = Material.STONE }
        val air = world.getBlockAt(1, 0, 0).apply { type = Material.AIR }

        assertEquals("stone", TemplateItems.blockIdAt(stone))
        assertNull(TemplateItems.blockIdAt(air))
    }

    @Test
    fun `the module appears in the builtin list of the bridge`() {
        assertEquals(listOf(TemplateBridge().id), builtinModules().map { it.id })
    }

    @Test
    fun `the module registers its provider`() {
        val providers = RecordingProviders()
        TemplateBridge().onLoad(
            object : Registries {
                override val moduleData get() = error("not used")
                override val behaviorStates get() = error("not used")
                override val needs get() = error("not used")
                override val personalityAxes get() = error("not used")
                override val emotions get() = error("not used")
                override val placeholders get() = error("not used")
                override val placeholderProviders get() = error("not used")
                override val lootProviders get() = error("not used")
                override val seasonProviders get() = error("not used")
                override val protectionProviders get() = error("not used")
                override val guiTabs get() = error("not used")
                override val stations get() = error("not used")
                override val cropProviders get() = error("not used")
                override val genetics get() = error("not used")
                override val itemProviders: ItemProviders get() = providers
            },
        )

        assertEquals(TemplateItems, providers.registered.single())
    }
}

private class RecordingProviders : ItemProviders {
    val registered = mutableListOf<ItemProvider>()

    override fun register(provider: ItemProvider) {
        registered += provider
    }

    override fun get(namespace: String): ItemProvider? = registered.firstOrNull { it.namespace == namespace }

    override fun all(): Collection<ItemProvider> = registered

    override fun item(
        ref: ItemRef,
        amount: Int,
    ): ItemStack? = get(ref.provider)?.item(ref.id, amount)

    override fun refOf(stack: ItemStack): ItemRef? = null
}
