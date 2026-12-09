package dev.roxandi.manimals.core.items

import dev.roxandi.manimals.api.providers.ItemProvider
import dev.roxandi.manimals.api.providers.ItemProviders
import dev.roxandi.manimals.api.providers.ItemRef
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack

/** The vanilla items: `minecraft:wheat` is `Material.WHEAT`, and an empty hand claims nothing. */
public object MinecraftItems : ItemProvider {
    override val namespace: String get() = "minecraft"

    override fun item(
        id: String,
        amount: Int,
    ): ItemStack? {
        val material = Material.matchMaterial(id)?.takeUnless { it.isAir } ?: return null
        return ItemStack(material, amount.coerceAtLeast(1))
    }

    override fun idOf(stack: ItemStack): String? =
        stack.type
            .takeUnless { it.isAir }
            ?.key
            ?.key

    override fun blockIdAt(block: Block): String? =
        block.type
            .takeUnless { it.isAir }
            ?.key
            ?.key
}

/**
 * The item providers of the server. The vanilla one is there from the start; a bridge adds its own in `onLoad`,
 * and after that the set is frozen.
 */
public class CoreItemProviders : ItemProviders {
    private val providers = LinkedHashMap<String, ItemProvider>()

    // Bridges first: a custom item looks like its vanilla base to the game, so it must answer before `minecraft:`.
    private var lookups: List<ItemProvider> = emptyList()

    private var frozen: Boolean = false

    init {
        register(MinecraftItems)
    }

    public override fun register(provider: ItemProvider) {
        check(!frozen) { "the item providers are frozen; ${provider.namespace} is too late" }
        check(providers[provider.namespace] == null) { "the item provider ${provider.namespace} is registered twice" }
        providers[provider.namespace] = provider
        lookups = providers.values.sortedBy { it.namespace == MinecraftItems.namespace }
    }

    public override fun get(namespace: String): ItemProvider? = providers[namespace]

    public override fun all(): Collection<ItemProvider> = lookups

    public override fun item(
        ref: ItemRef,
        amount: Int,
    ): ItemStack? = providers[ref.provider]?.item(ref.id, amount)

    public override fun refOf(stack: ItemStack): ItemRef? =
        lookups.firstNotNullOfOrNull { provider ->
            provider.idOf(stack)?.let { ItemRef(provider.namespace, it) }
        }

    /** Stops every change; the content is compiled once the providers are known. */
    public fun freeze() {
        frozen = true
    }
}
