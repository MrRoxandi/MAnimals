package dev.roxandi.manimals.bridge.template

import dev.roxandi.manimals.api.AnimalModule
import dev.roxandi.manimals.api.NamespacedId
import dev.roxandi.manimals.api.Registries
import dev.roxandi.manimals.api.providers.ItemProvider
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

/** The id of the sample item inside the item data, so the provider tells its items from the vanilla ones. */
private val KEY: NamespacedKey = NamespacedKey("manimals", "template_item")

/**
 * A bridge, which the content sees as `template:sample`. Copy this folder, rename the module, the package and the
 * namespace, and put the items of your plugin into [TemplateItems]; the checks of this folder show what a bridge
 * owes the plugin.
 */
public class TemplateBridge : AnimalModule {
    override val id: NamespacedId = NamespacedId.of("bridge/template")

    override fun onLoad(registries: Registries) {
        registries.itemProviders.register(TemplateItems)
    }
}

/** The items of the sample plugin: one stick that says which item it is. */
public object TemplateItems : ItemProvider {
    override val namespace: String get() = "template"

    override fun item(
        id: String,
        amount: Int,
    ): ItemStack? {
        if (id != SAMPLE) return null
        return ItemStack(Material.STICK, amount.coerceAtLeast(1)).apply {
            itemMeta =
                itemMeta.apply {
                    persistentDataContainer.set(KEY, PersistentDataType.STRING, "$namespace:$id")
                }
        }
    }

    override fun idOf(stack: ItemStack): String? {
        val marker = stack.itemMeta?.persistentDataContainer?.get(KEY, PersistentDataType.STRING) ?: return null
        val prefix = "$namespace:"
        return marker.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
    }

    override fun blockIdAt(block: Block): String? =
        block.type
            .takeUnless { it.isAir }
            ?.key
            ?.key

    public const val SAMPLE: String = "sample"
}
