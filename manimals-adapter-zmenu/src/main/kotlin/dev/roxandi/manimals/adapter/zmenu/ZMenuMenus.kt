package dev.roxandi.manimals.adapter.zmenu

import fr.maxlego08.menu.api.InventoryManager
import fr.maxlego08.menu.api.MenuPlugin
import fr.maxlego08.menu.api.exceptions.InventoryException
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.io.IOException

/** The name of the plugin in `paper-plugin.yml`; it is a required dependency of MAnimals. */
private const val ZMENU = "zMenu"

/**
 * The card through the [InventoryManager] of zMenu: the generated inventory is written to `gui/card.yml` of the data
 * folder and loaded as an inventory of MAnimals, so zMenu reloads it with the other plugins. Without zMenu nothing is
 * installed; the server does not start without it anyway.
 */
internal class ZMenuMenus(
    private val plugin: Plugin,
    private val log: (String) -> Unit = {},
) : CardMenu {
    private val manager: InventoryManager? by lazy {
        (plugin.server.pluginManager.getPlugin(ZMENU) as? MenuPlugin)?.inventoryManager
    }

    override fun install(yaml: String): Boolean {
        val manager = manager ?: return false
        val file =
            plugin.dataFolder
                .toPath()
                .resolve("gui/$CARD.yml")
                .toFile()
        return try {
            file.parentFile?.mkdirs()
            file.writeText(yaml)
            manager.loadInventory(plugin, file)
            manager.getInventory(plugin, CARD).isPresent
        } catch (e: IOException) {
            log("MAnimals: cannot write the animal card: ${e.message}")
            false
        } catch (e: InventoryException) {
            // zMenu reports a broken inventory with its own exception; the card is off and the rest still works.
            log("MAnimals: zMenu did not take the animal card: ${e.message}")
            false
        }
    }

    override fun open(player: Player) {
        manager?.openInventory(player, plugin, CARD)
    }

    override fun uninstall() {
        manager?.deleteInventories(plugin)
    }
}
