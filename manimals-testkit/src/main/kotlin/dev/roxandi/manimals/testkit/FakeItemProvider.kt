package dev.roxandi.manimals.testkit

import dev.roxandi.manimals.api.providers.ItemProvider
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

private val KEY: NamespacedKey = NamespacedKey("manimals", "fake_item")

/**
 * A provider of a plugin that is not installed: it has the [ids] of its namespace, each a named paper. Creating a
 * stack needs a server, so the tests of a fake run under MockBukkit.
 */
class FakeItemProvider(
    override val namespace: String,
    private val ids: Set<String>,
) : ItemProvider {
    override fun item(
        id: String,
        amount: Int,
    ): ItemStack? {
        if (id !in ids) return null
        return ItemStack(Material.PAPER, amount.coerceAtLeast(1)).apply {
            itemMeta =
                itemMeta.apply {
                    persistentDataContainer.set(KEY, PersistentDataType.STRING, "$namespace:$id")
                }
        }
    }

    override fun idOf(stack: ItemStack): String? {
        val value = stack.itemMeta?.persistentDataContainer?.get(KEY, PersistentDataType.STRING) ?: return null
        val prefix = "$namespace:"
        return value.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
    }

    override fun blockIdAt(block: Block): String? = null
}
