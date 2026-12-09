package dev.roxandi.manimals.bridge.craftengine

import dev.roxandi.manimals.api.providers.ItemProvider
import net.momirealms.craftengine.core.block.BlockManager
import net.momirealms.craftengine.core.entity.player.Player
import net.momirealms.craftengine.core.item.ItemManager
import net.momirealms.craftengine.core.util.Key
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack

/**
 * The items and blocks of CraftEngine. An id is written without the namespace, so `craftengine:farm:egg` asks for
 * the CraftEngine item `farm:egg`. The manager interfaces are mockable; the static entry points of the Bukkit module
 * are behind [CraftEngineGlue].
 */
internal class CraftEngineItemProvider(
    private val items: ItemManager,
    private val blocks: BlockManager,
    private val glue: CraftEngineGlue,
) : ItemProvider {
    override val namespace: String get() = "craftengine"

    override fun item(
        id: String,
        amount: Int,
    ): ItemStack? {
        val buildable = items.getBuildableItem(Key.of(id)).orElse(null) ?: return null
        return glue.toStack(buildable.buildItem(null as Player?))?.apply { this.amount = amount.coerceAtLeast(1) }
    }

    override fun idOf(stack: ItemStack): String? = glue.idOf(stack)

    override fun blockIdAt(block: Block): String? = glue.idOf(block)

    /** Whether CraftEngine has a block of [id]; a station of the content is checked with it. */
    public fun hasBlock(id: String): Boolean = Key.of(id) in blocks.loadedBlocks()
}
