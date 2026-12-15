package dev.roxandi.manimals.bridge.craftengine

import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.providers.ItemProvider
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.ItemRef
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CraftEngineBridgeTest {
    @Test
    fun `the module registers its provider under its namespace`() {
        val providers = RecordingProviders()
        val provider =
            object : ItemProvider {
                override val namespace: String get() = "craftengine"

                override fun item(
                    id: String,
                    amount: Int,
                ): ItemStack? = null

                override fun idOf(stack: ItemStack): String? = null

                override fun blockIdAt(block: Block): String? = null
            }
        CraftEngineBridge { provider }.onLoad(
            object : Registries {
                override val moduleData get() = error("not used")
                override val behaviorStates get() = error("not used")
                override val needs get() = error("not used")
                override val personalityAxes get() = error("not used")
                override val emotions get() = error("not used")
                override val placeholders get() = error("not used")
                override val placeholderProviders get() = error("not used")
                override val itemProviders: ItemProviders get() = providers
                override val lootProviders get() = error("not used")
                override val seasonProviders get() = error("not used")
                override val protectionProviders get() = error("not used")
                override val guiTabs get() = error("not used")
                override val stations get() = error("not used")
                override val cropProviders get() = error("not used")
                override val genetics get() = error("not used")
            },
        )

        assertEquals("craftengine", providers.registered.single().namespace)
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
